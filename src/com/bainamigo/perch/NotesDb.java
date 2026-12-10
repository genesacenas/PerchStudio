package com.bainamigo.perch;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;

class NotesDb extends SQLiteOpenHelper {
    static class Note {
        long id;
        String text;
    }

    NotesDb(Context c) {
        super(c, "perch.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE notes(id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "text TEXT NOT NULL, ts INTEGER NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) { }

    void add(String text) {
        ContentValues v = new ContentValues();
        v.put("text", text);
        v.put("ts", System.currentTimeMillis());
        getWritableDatabase().insert("notes", null, v);
    }

    void delete(long id) {
        getWritableDatabase().delete("notes", "id=?", new String[]{String.valueOf(id)});
    }

    List<Note> all() {
        List<Note> out = new ArrayList<>();
        Cursor c = getReadableDatabase().query("notes", new String[]{"id", "text"},
                null, null, null, null, "ts DESC");
        try {
            while (c.moveToNext()) {
                Note n = new Note();
                n.id = c.getLong(0);
                n.text = c.getString(1);
                out.add(n);
            }
        } finally {
            c.close();
        }
        return out;
    }
}
