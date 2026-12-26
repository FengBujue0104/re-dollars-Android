package mk.ry.redollars.legacy;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.util.*;

final class Cache extends SQLiteOpenHelper {
    Cache(Context ctx) { super(ctx, "reader.db", null, 1); }
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE feed (id INTEGER PRIMARY KEY, time INTEGER, author TEXT, body TEXT)");
    }
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
        throw new IllegalStateException();
    }
    List<Feed> readIfAvailable() {
        try { return read(); }
        catch (android.database.SQLException unavailable) { return Collections.emptyList(); }
    }
    List<Feed> read() {
        List<Feed> rows = new ArrayList<Feed>();
        Cursor cursor = getReadableDatabase().rawQuery("SELECT * FROM feed ORDER BY id ASC", null);
        try {
            while (cursor.moveToNext()) rows.add(new Feed(cursor.getLong(0),cursor.getLong(1),
                cursor.getString(2),cursor.getString(3)));
        } finally { cursor.close(); }
        return rows;
    }
    void update(List<Feed> incoming, boolean latest) {
        if (incoming.isEmpty() && !latest) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (latest) {
                long newest = android.database.DatabaseUtils.longForQuery(db,
                    "SELECT COALESCE(MAX(id),0) FROM feed", null);
                // After a long absence the recent page may no longer overlap the cache.
                // Start a fresh window so "earlier" can still retrieve the missing interval.
                if (newest > 0 && (incoming.isEmpty() || incoming.get(0).id > newest))
                    db.delete("feed",null,null);
            }
            for (Feed row : incoming) {
                db.execSQL("INSERT OR REPLACE INTO feed VALUES (?, ?, ?, ?)",
                    new Object[]{row.id, row.seconds, row.author, row.body});
            }
            db.execSQL("DELETE FROM feed WHERE id NOT IN (SELECT id FROM feed ORDER BY id DESC LIMIT " + Feed.MAX + ")");
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
}
