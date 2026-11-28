package org.pebbleos.wear;

import android.content.*;
import android.database.sqlite.*;

/** Completed ledger entries let acknowledged jobs skip reinstallation on retry. */
final class TransferLedger extends SQLiteOpenHelper {
    TransferLedger(Context context) { super(context,"transfers.db",null,1); }
    @Override public void onCreate(SQLiteDatabase db) { db.execSQL("CREATE TABLE completed(id TEXT PRIMARY KEY, sha TEXT, finished INTEGER)"); }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { throw new IllegalStateException("Unsupported transfer schema"); }
    boolean completed(String id, String sha) {
        try (var c = getReadableDatabase().rawQuery("SELECT sha FROM completed WHERE id=?",new String[]{id})) {
            if (!c.moveToFirst()) return false;
            if (!sha.equals(c.getString(0))) throw new IllegalArgumentException("Transfer ID reused with different content");
            return true;
        }
    }
    void complete(String id, String sha) {
        ContentValues row = new ContentValues(); row.put("id",id); row.put("sha",sha); row.put("finished",System.currentTimeMillis());
        SQLiteDatabase db = getWritableDatabase(); db.beginTransaction();
        try {
            db.insertWithOnConflict("completed",null,row,SQLiteDatabase.CONFLICT_REPLACE);
            db.execSQL("DELETE FROM completed WHERE id NOT IN (SELECT id FROM completed ORDER BY finished DESC LIMIT 256)");
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
}
