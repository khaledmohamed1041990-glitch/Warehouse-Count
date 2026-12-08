package com.khaled.warehousecount

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

 data class InventoryRow(val id: Long, val location: String, val part: String, val quantity: Int, val updatedAt: Long)

class InventoryDb(context: Context) : SQLiteOpenHelper(context, "warehouse_count.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE inventory (id INTEGER PRIMARY KEY AUTOINCREMENT, location TEXT NOT NULL, part TEXT NOT NULL, quantity INTEGER NOT NULL CHECK(quantity > 0), updated_at INTEGER NOT NULL, UNIQUE(location, part))")
        db.execSQL("CREATE INDEX idx_inventory_location ON inventory(location)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun addOrIncrement(location: String, part: String, firstQuantity: Int): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val cursor = db.rawQuery("SELECT id FROM inventory WHERE location=? AND part=?", arrayOf(location, part))
            val exists = cursor.use { it.moveToFirst() }
            val now = System.currentTimeMillis()
            if (exists) {
                db.execSQL("UPDATE inventory SET quantity=quantity+1, updated_at=? WHERE location=? AND part=?", arrayOf(now, location, part))
            } else {
                val values = ContentValues().apply {
                    put("location", location); put("part", part); put("quantity", firstQuantity); put("updated_at", now)
                }
                db.insertOrThrow("inventory", null, values)
            }
            db.setTransactionSuccessful()
            exists
        } finally { db.endTransaction() }
    }

    fun updateQuantity(id: Long, quantity: Int) {
        writableDatabase.execSQL("UPDATE inventory SET quantity=?, updated_at=? WHERE id=?", arrayOf(quantity, System.currentTimeMillis(), id))
    }
    fun delete(id: Long) { writableDatabase.delete("inventory", "id=?", arrayOf(id.toString())) }
    fun all(search: String = ""): List<InventoryRow> {
        val result = mutableListOf<InventoryRow>()
        val sql = if (search.isBlank()) "SELECT * FROM inventory ORDER BY location, part" else "SELECT * FROM inventory WHERE location LIKE ? OR part LIKE ? ORDER BY location, part"
        val args = if (search.isBlank()) null else arrayOf("%$search%", "%$search%")
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) result.add(InventoryRow(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4)))
        }
        return result
    }
    fun countRows(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM inventory", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    fun totalQty(): Int = readableDatabase.rawQuery("SELECT COALESCE(SUM(quantity),0) FROM inventory", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
}
