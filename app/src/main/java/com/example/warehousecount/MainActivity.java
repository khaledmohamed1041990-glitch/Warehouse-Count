package com.example.warehousecount;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.common.InputImage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private static class StockRow {
        String location, part;
        int qty;
        StockRow(String l, String p, int q) { location=l; part=p; qty=q; }
    }
    private static class UndoState {
        String location, part; int oldQty; boolean existed;
        UndoState(String l,String p,int q,boolean e){location=l;part=p;oldQty=q;existed=e;}
    }

    private final List<StockRow> rows = new ArrayList<>();
    private String activeLocation = "";
    private String lastScan = "—";
    private UndoState lastUndo;
    private LinearLayout root, listBox;
    private TextView activeText, lastText, countText, statusText;
    private PreviewView previewView;
    private boolean cameraBound = false;
    private boolean scanLocked = false;
    private ExecutorService cameraExecutor;
    private BarcodeScanner scanner;
    private ActivityResultLauncher<String> cameraPermission;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadData();
        cameraExecutor = Executors.newSingleThreadExecutor();
        scanner = BarcodeScanning.getClient();
        cameraPermission = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) startCamera(); else toast("Camera permission is required to scan barcodes.");
        });
        buildUi();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera();
        else cameraPermission.launch(Manifest.permission.CAMERA);
    }

    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density); }
    private TextView text(String value, int size, boolean bold) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(Color.rgb(30,40,52));
        if (bold) t.setTypeface(null, 1); t.setPadding(dp(4),dp(5),dp(4),dp(5)); return t;
    }
    private Button button(String label) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false); return b;
    }
    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(14),dp(12),dp(14),dp(18));
        scroll.addView(root); setContentView(scroll);
        root.addView(text("WAREHOUSE COUNT",22,true));
        root.addView(text("Offline inventory counting",14,false));
        activeText = text("ACTIVE LOCATION: Not set",18,true); activeText.setTextColor(Color.rgb(21,101,192)); root.addView(activeText);
        lastText = text("LAST SCAN: —",14,false); root.addView(lastText);
        statusText = text("Ready to scan a Location barcode (8 digits).",14,true); statusText.setTextColor(Color.rgb(46,125,50)); root.addView(statusText);
        previewView = new PreviewView(this); previewView.setMinimumHeight(dp(220));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1,dp(230)); pp.setMargins(0,dp(8),0,dp(8)); root.addView(previewView,pp);
        LinearLayout actions = new LinearLayout(this); actions.setOrientation(LinearLayout.HORIZONTAL);
        Button manual = button("Manual Entry"); manual.setOnClickListener(v -> manualEntry()); actions.addView(manual,new LinearLayout.LayoutParams(0,-2,1));
        Button undo = button("Undo Last"); undo.setOnClickListener(v -> undoLast()); actions.addView(undo,new LinearLayout.LayoutParams(0,-2,1)); root.addView(actions);
        Button change = button("Change Location"); change.setOnClickListener(v -> manualLocation()); root.addView(change);
        Button search = button("Search Part Number"); search.setOnClickListener(v -> searchPart()); root.addView(search);
        Button export = button("Export CSV"); export.setOnClickListener(v -> exportCsv()); root.addView(export);
        countText = text("Records: 0 | Total quantity: 0",15,true); root.addView(countText);
        root.addView(text("COUNT RECORDS",17,true));
        listBox = new LinearLayout(this); listBox.setOrientation(LinearLayout.VERTICAL); root.addView(listBox);
        refreshUi();
    }

    private void startCamera() {
        if (cameraBound) return;
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                ProcessCameraProvider provider = future.get();
                Preview preview = new Preview.Builder().build(); preview.setSurfaceProvider(previewView.getSurfaceProvider());
                ImageAnalysis analysis = new ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                analysis.setAnalyzer(cameraExecutor, imageProxy -> {
                    if (scanLocked) { imageProxy.close(); return; }
                    android.media.Image media = imageProxy.getImage();
                    if (media == null) { imageProxy.close(); return; }
                    InputImage input = InputImage.fromMediaImage(media, imageProxy.getImageInfo().getRotationDegrees());
                    scanner.process(input).addOnSuccessListener(barcodes -> {
                        if (!barcodes.isEmpty() && !scanLocked) {
                            String value = barcodes.get(0).getRawValue();
                            if (value != null) {
                                scanLocked = true;
                                runOnUiThread(() -> handleScan(value));
                            }
                        }
                    }).addOnCompleteListener(task -> imageProxy.close());
                });
                provider.unbindAll(); provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis); cameraBound=true;
            } catch (Exception e) { toast("Could not start camera: " + e.getMessage()); }
        }, ContextCompat.getMainExecutor(this));
    }

    private void handleScan(String raw) {
        String value = raw == null ? "" : raw.trim();
        lastScan = value; lastText.setText("LAST SCAN: " + value);
        if (value.matches("[0-9]{8}")) {
            if (!activeLocation.equals(value)) {
                if (!activeLocation.isEmpty()) new AlertDialog.Builder(this).setTitle("Change active location?")
                    .setMessage("Previous location records will remain saved. Switch to " + value + "?")
                    .setNegativeButton("Cancel", (d,w)->{status("Location unchanged.",false); unlockScan();})
                    .setPositiveButton("Switch", (d,w)->{activeLocation=value; saveData(); refreshUi(); status("Active location changed to " + value,true); unlockScan();}).show();
                else { activeLocation=value; saveData(); refreshUi(); status("Active location set to " + value,true); unlockScan(); }
            } else { status("This location is already active.",true); unlockScan(); }
            return;
        }
        if (activeLocation.isEmpty()) { status("Scan an 8-digit Location before scanning Part Numbers.",false); unlockScan(); return; }
        if (!value.matches("[A-Za-z0-9]+") || !value.matches(".*[A-Za-z].*")) { status("Invalid Part Number. Use letters and numbers, with at least one letter.",false); unlockScan(); return; }
        addPart(value);
    }

    private void addPart(String part) {
        StockRow found = find(activeLocation,part);
        if (found != null) {
            lastUndo = new UndoState(activeLocation,part,found.qty,true); found.qty++;
            saveData(); refreshUi(); status("Quantity increased by 1: " + part,true); unlockScan();
        } else {
            EditText qty = new EditText(this); qty.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); qty.setHint("Enter counted quantity");
            new AlertDialog.Builder(this).setTitle("First scan: " + part).setMessage("Location: " + activeLocation).setView(qty)
                .setCancelable(false).setNegativeButton("Cancel",(d,w)->{status("Scan cancelled.",false);unlockScan();})
                .setPositiveButton("Save",(d,w)->{
                    String s=qty.getText().toString().trim();
                    if (s.isEmpty() || parseQty(s)<=0) { status("Enter a quantity greater than zero.",false); unlockScan(); return; }
                    rows.add(new StockRow(activeLocation,part,parseQty(s))); lastUndo=new UndoState(activeLocation,part,0,false);
                    saveData(); refreshUi(); status("Saved " + part + " | Qty: " + s,true); unlockScan();
                }).show();
        }
    }
    private int parseQty(String s) { try { return Integer.parseInt(s); } catch(Exception e) { return -1; } }
    private StockRow find(String loc,String part) { for(StockRow r:rows) if(r.location.equals(loc)&&r.part.equalsIgnoreCase(part)) return r; return null; }
    private void unlockScan() { scanLocked=false; }
    private void status(String s,boolean ok) { statusText.setText(s); statusText.setTextColor(ok?Color.rgb(46,125,50):Color.rgb(198,40,40)); }
    private void toast(String s) { Toast.makeText(this,s,Toast.LENGTH_LONG).show(); }

    private void manualEntry() {
        EditText code = new EditText(this); code.setHint("8-digit Location or Part Number");
        new AlertDialog.Builder(this).setTitle("Manual Scan Entry").setView(code).setNegativeButton("Cancel",null)
            .setPositiveButton("Continue",(d,w)->handleScan(code.getText().toString())).show();
    }
    private void manualLocation() {
        EditText loc = new EditText(this); loc.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); loc.setHint("Exactly 8 digits");
        new AlertDialog.Builder(this).setTitle("Set Active Location").setView(loc).setNegativeButton("Cancel",null)
            .setPositiveButton("Set",(d,w)->handleScan(loc.getText().toString())).show();
    }
    private void undoLast() {
        if(lastUndo==null){status("There is no scan to undo.",false);return;}
        StockRow r=find(lastUndo.location,lastUndo.part);
        if(lastUndo.existed && r!=null) r.qty=lastUndo.oldQty;
        else if(r!=null) rows.remove(r);
        lastUndo=null; saveData(); refreshUi(); status("Last scan operation undone.",true);
    }
    private void searchPart() {
        EditText q=new EditText(this); q.setHint("Enter Part Number");
        new AlertDialog.Builder(this).setTitle("Search").setView(q).setNegativeButton("Cancel",null).setPositiveButton("Search",(d,w)->{
            String term=q.getText().toString().trim(); StringBuilder out=new StringBuilder();
            for(StockRow r:rows) if(r.part.toLowerCase().contains(term.toLowerCase())) out.append(r.part).append(" | Location: ").append(r.location).append(" | Qty: ").append(r.qty).append("\n");
            new AlertDialog.Builder(this).setTitle("Search Results").setMessage(out.length()==0?"No matching records.":out.toString()).setPositiveButton("OK",null).show();
        }).show();
    }
    private void editRow(StockRow row) {
        EditText qty=new EditText(this); qty.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); qty.setText(String.valueOf(row.qty));
        new AlertDialog.Builder(this).setTitle("Edit quantity").setMessage(row.part+" | "+row.location).setView(qty)
            .setNegativeButton("Cancel",null).setNeutralButton("Delete",(d,w)->new AlertDialog.Builder(this).setMessage("Delete this record?").setNegativeButton("Cancel",null).setPositiveButton("Delete",(dd,ww)->{rows.remove(row);saveData();refreshUi();}).show())
            .setPositiveButton("Save",(d,w)->{int n=parseQty(qty.getText().toString().trim());if(n>0){row.qty=n;saveData();refreshUi();}else toast("Quantity must be greater than zero.");}).show();
    }
    private void refreshUi() {
        if(activeText!=null) activeText.setText("ACTIVE LOCATION: "+(activeLocation.isEmpty()?"Not set":activeLocation));
        if(listBox==null)return;
        listBox.removeAllViews(); int total=0;
        List<StockRow> sorted=new ArrayList<>(rows); Collections.sort(sorted, Comparator.comparing((StockRow r)->r.location).thenComparing(r->r.part));
        for(StockRow r:sorted){total+=r.qty; TextView item=text(r.part+"\nLocation: "+r.location+"     Quantity: "+r.qty+"\nTap to edit / delete",15,true); item.setBackgroundColor(Color.rgb(240,244,248)); item.setPadding(dp(10),dp(10),dp(10),dp(10)); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(3),0,dp(3));listBox.addView(item,lp);item.setOnClickListener(v->editRow(r));}
        countText.setText("Records: "+rows.size()+" | Total quantity: "+total);
    }
    private void saveData() {
        try { JSONArray a=new JSONArray(); for(StockRow r:rows){JSONObject o=new JSONObject();o.put("location",r.location);o.put("part",r.part);o.put("qty",r.qty);a.put(o);} getSharedPreferences("warehouse_count",MODE_PRIVATE).edit().putString("rows",a.toString()).putString("active",activeLocation).apply(); }
        catch(Exception ignored){}
    }
    private void loadData() {
        try { String s=getSharedPreferences("warehouse_count",MODE_PRIVATE).getString("rows","[]");JSONArray a=new JSONArray(s);for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);rows.add(new StockRow(o.getString("location"),o.getString("part"),o.getInt("qty")));}activeLocation=getSharedPreferences("warehouse_count",MODE_PRIVATE).getString("active",""); }
        catch(Exception ignored){}
    }
    private void exportCsv() {
        try {
            StringBuilder csv=new StringBuilder("Location,Part Number,Quantity\n");
            for(StockRow r:rows) csv.append(csv(r.location)).append(',').append(csv(r.part)).append(',').append(r.qty).append('\n');
            ContentValues values=new ContentValues(); values.put(MediaStore.Downloads.DISPLAY_NAME,"WarehouseCount.csv"); values.put(MediaStore.Downloads.MIME_TYPE,"text/csv");
            Uri uri=getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
            if(uri==null)throw new Exception("Could not create file");
            try(OutputStream os=getContentResolver().openOutputStream(uri)){os.write(csv.toString().getBytes(StandardCharsets.UTF_8));}
            status("CSV exported to Downloads/WarehouseCount.csv",true);
        } catch(Exception e){toast("Export failed: "+e.getMessage());}
    }
    private String csv(String s){return "\""+s.replace("\"","\"\"")+"\"";}
    @Override protected void onDestroy(){super.onDestroy();if(cameraExecutor!=null)cameraExecutor.shutdown();if(scanner!=null)scanner.close();}
}
