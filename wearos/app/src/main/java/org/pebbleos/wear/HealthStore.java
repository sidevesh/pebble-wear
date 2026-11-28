package org.pebbleos.wear;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;

/** Android owns persisted observations; loading this class never loads the firmware. */
final class HealthStore extends SQLiteOpenHelper {
    static final int DAYS = 30, METRICS = 10;
    HealthStore(Context context) { super(context, "health.db", null, 5); }
    HealthStore(Context context, String name) { super(context, name, null, 5); }
    @Override public void onCreate(SQLiteDatabase db) {
        stepTable(db);
        historyTables(db);
        minuteTable(db);
        extraTables(db);
        db.execSQL("CREATE TABLE observation(day TEXT, metric INTEGER, value INTEGER, observed INTEGER, source TEXT, PRIMARY KEY(day,metric))");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) historyTables(db);
        if (oldVersion < 3) minuteTable(db);
        if (oldVersion < 4) extraTables(db);
        if (oldVersion < 5) stepTable(db);
    }
    private void stepTable(SQLiteDatabase db) {db.execSQL("CREATE TABLE phone_steps(start INTEGER PRIMARY KEY,end INTEGER,steps INTEGER)");}
    long[] stepSnapshot() {
        try(Cursor cursor=getReadableDatabase().rawQuery("SELECT start,end,steps FROM phone_steps WHERE end>=? ORDER BY start LIMIT 43200",new String[]{Long.toString(System.currentTimeMillis()-30L*86400000)})) {
            long[] rows=new long[cursor.getCount()*3];int at=0;while(cursor.moveToNext())for(int i=0;i<3;i++)rows[at++]=cursor.getLong(i);return rows;
        }
    }
    private void extraTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE workout(start INTEGER,end INTEGER,type INTEGER,PRIMARY KEY(start,end,type))");
        db.execSQL("CREATE TABLE phone_heart(utc INTEGER PRIMARY KEY,bpm INTEGER)");
        db.execSQL("CREATE TABLE phone_extra(id INTEGER PRIMARY KEY CHECK(id=1),workouts_allowed INTEGER)");
    }
    private void minuteTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE heart_minute(utc INTEGER PRIMARY KEY,bpm INTEGER,observed INTEGER)");
    }
    void putHeartMinute(long bpm, Instant at) {
        if (bpm < 1 || bpm > 255 || at.isAfter(Instant.now().plusSeconds(60))) return;
        long minute = Math.floorDiv(at.getEpochSecond(),60)*60;
        if (minute < Instant.now().minusSeconds(30L*86400).getEpochSecond()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("INSERT INTO heart_minute VALUES(?,?,?) ON CONFLICT(utc) DO UPDATE SET bpm=excluded.bpm,observed=excluded.observed WHERE excluded.observed>=heart_minute.observed",new Object[]{minute,bpm,at.getEpochSecond()});
        db.delete("heart_minute","utc<?",new String[]{Long.toString(Instant.now().minusSeconds(30L*86400).getEpochSecond())});
    }
    long[] heartSnapshot() {

        try (Cursor c = getReadableDatabase().rawQuery("SELECT utc,bpm FROM (SELECT utc,bpm FROM heart_minute UNION ALL SELECT utc,bpm FROM phone_heart p WHERE NOT EXISTS (SELECT 1 FROM heart_minute h WHERE h.utc=p.utc)) WHERE utc>=? ORDER BY utc LIMIT 43200",new String[]{Long.toString(Instant.now().minusSeconds(30L*86400).getEpochSecond())})) {
            long[] values=new long[c.getCount()*2];int i=0;
            while(c.moveToNext()) {values[i++]=c.getLong(0);values[i++]=c.getLong(1);}
            return values;
        }
    }
    private void historyTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sleep(start INTEGER, end INTEGER, PRIMARY KEY(start,end))");
        db.execSQL("CREATE TABLE phone_meta(id INTEGER PRIMARY KEY CHECK(id=1), synced INTEGER, source TEXT, zone TEXT, sleep_allowed INTEGER)");
    }
    void put(int metric, long value, Instant observed, String source) {
        if (metric < 0 || metric >= METRICS || value < 0 || value > Integer.MAX_VALUE ||
                observed.isAfter(Instant.now().plusSeconds(60))) return;
        String day = observed.atZone(ZoneId.systemDefault()).toLocalDate().toString();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            // Daily totals are replacements, never sums of repeatedly delivered observations.
            try (Cursor c = db.rawQuery("SELECT observed,source FROM observation WHERE day=? AND metric=?",
                    new String[]{day, Integer.toString(metric)})) {
                if (c.moveToFirst() && c.getLong(0) > observed.getEpochSecond() &&
                    !(source.equals("health-services") && c.getString(1).startsWith("health-connect:"))) return;
            }
            ContentValues row = new ContentValues();
            row.put("day", day); row.put("metric", metric); row.put("value", value);
            row.put("observed", observed.getEpochSecond()); row.put("source", source);
            db.insertWithOnConflict("observation", null, row, SQLiteDatabase.CONFLICT_REPLACE);
            db.delete("observation", "day<?", new String[]{LocalDate.now().minusDays(DAYS).toString()});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    long[][] snapshot() {
        long[][] result = new long[2][DAYS * METRICS];
        Arrays.fill(result[0], -1);
        LocalDate today = LocalDate.now();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day,metric,value,observed FROM observation WHERE day>=?",
                new String[]{today.minusDays(DAYS - 1).toString()})) {
            while (c.moveToNext()) {
                long days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(c.getString(0)), today);
                int metric = c.getInt(1);
                if (days >= 0 && days < DAYS && metric >= 0 && metric < METRICS) {
                    int index = (int)days * METRICS + metric;
                    result[0][index] = c.getLong(2); result[1][index] = c.getLong(3);
                }
            }
        }
        return result;
    }
    void clearPhoneAt(long synced) {
        if(synced<=0 || synced>System.currentTimeMillis()+60000) throw new IllegalArgumentException("Invalid revocation timestamp");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            try(Cursor prior=db.rawQuery("SELECT synced FROM phone_meta WHERE id=1",null)) { if(prior.moveToFirst() && prior.getLong(0)>synced)return; }
            db.delete("observation","source LIKE ?",new String[]{"health-connect:%"});
            for(String table:new String[]{"sleep","workout","phone_heart","phone_steps","phone_meta","phone_extra"})db.delete(table,null,null);
            db.execSQL("INSERT INTO phone_meta VALUES(1,?,?,?,0)",new Object[]{synced,"revoked",ZoneId.systemDefault().getId()});
            db.execSQL("INSERT INTO phone_extra VALUES(1,0)");db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    void clearLegacyPhone() {
        try(Cursor extra=getReadableDatabase().rawQuery("SELECT id FROM phone_extra WHERE id=1",null)) {
            if(extra.moveToFirst()) return;
        }
        clearPhone();
    }
    void clearPhone() {
        SQLiteDatabase db = getWritableDatabase(); db.beginTransaction();
        try { db.delete("observation", "source LIKE ?", new String[]{"health-connect:%"}); db.delete("sleep",null,null); db.delete("phone_meta",null,null); db.delete("phone_heart",null,null); db.delete("phone_steps",null,null); db.delete("phone_extra",null,null); db.delete("workout",null,null); db.setTransactionSuccessful(); }
        finally { db.endTransaction(); }
    }
    void clearWear() { SQLiteDatabase db = getWritableDatabase(); db.beginTransaction();
        try { db.delete("observation","source=?",new String[]{"health-services"}); db.delete("heart_minute",null,null); db.setTransactionSuccessful(); }
        finally { db.endTransaction(); }
    }
    void clear() { clearPhone(); clearWear(); getWritableDatabase().delete("observation",null,null); }
    long[] sleepSnapshot() {
        try (Cursor meta = getReadableDatabase().rawQuery("SELECT sleep_allowed FROM phone_meta WHERE id=1",null)) {
            if (!meta.moveToFirst() || meta.getInt(0) == 0) return null;
        }
        java.util.ArrayList<Long> spans = new java.util.ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT start,end FROM sleep WHERE end>? ORDER BY start DESC LIMIT 256",new String[]{Long.toString(Instant.now().minusSeconds(30L*86400).getEpochSecond())})) {
            while (c.moveToNext()) { spans.add(c.getLong(0)); spans.add(c.getLong(1)); }
        }
        long[] result = new long[spans.size()]; for (int i=0;i<result.length;i++) result[i]=spans.get(i); return result;
    }
    long[] workoutSnapshot() {
        try (Cursor meta=getReadableDatabase().rawQuery("SELECT workouts_allowed FROM phone_extra WHERE id=1",null)) {
            if (!meta.moveToFirst() || meta.getInt(0)==0) return null;
        }
        java.util.ArrayList<Long> result=new java.util.ArrayList<>();
        try (Cursor c=getReadableDatabase().rawQuery("SELECT start,end,type FROM workout ORDER BY start DESC LIMIT 256",null)) {
            while(c.moveToNext()) for(int i=0;i<3;i++) result.add(c.getLong(i));
        }
        long[] values=new long[result.size()]; for(int i=0;i<values.length;i++) values[i]=result.get(i); return values;
    }
    void replacePhone(String source, java.util.List<String> days, long[] values, long[] observed) {
        replacePhone(source,days,values,observed,null,System.currentTimeMillis(),ZoneId.systemDefault().getId());
    }
    void replacePhone(String source, java.util.List<String> days, long[] values, long[] observed, long[] sleep, long synced, String zone) {
        replacePhone(source,days,values,observed,sleep,synced,zone,null,null);
    }
    void replacePhone(String source, java.util.List<String> days, long[] values, long[] observed, long[] sleep, long synced, String zone, long[] workouts, long[] heart) {
        replacePhone(source,days,values,observed,sleep,synced,zone,workouts,heart,null);
    }
    void replacePhone(String source, java.util.List<String> days, long[] values, long[] observed, long[] sleep, long synced, String zone, long[] workouts, long[] heart,long[] steps) {
        if(steps!=null && (steps.length%3!=0 || steps.length>129600))throw new IllegalArgumentException("Invalid step history");
        if ((workouts!=null && (workouts.length%3!=0 || workouts.length>768)) || (heart!=null && (heart.length%2!=0 || heart.length>86400))) throw new IllegalArgumentException("Invalid history length");
        if (source == null || source.isBlank() || source.length() > 256 || values == null || observed == null || days == null || days.size() != DAYS || values.length != DAYS * METRICS || observed.length != values.length)
            throw new IllegalArgumentException("Invalid phone health snapshot");
        if (synced <= 0 || synced > System.currentTimeMillis()+60000 || zone == null ||
                (sleep != null && (sleep.length > 512 || sleep.length%2 != 0))) throw new IllegalArgumentException("Invalid health history metadata");
        boolean sameZone = ZoneId.of(zone).getRules().equals(ZoneId.systemDefault().getRules());
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            try (Cursor prior = db.rawQuery("SELECT synced FROM phone_meta WHERE id=1",null)) {
                if (prior.moveToFirst() && prior.getLong(0) > synced) return;
            }
            db.delete("workout",null,null); db.delete("phone_heart",null,null); db.delete("phone_steps",null,null);
            long cutoff=Instant.now().minusSeconds(31L*86400).getEpochSecond(), now=Instant.now().getEpochSecond();
            if (workouts!=null) for(int i=0;i<workouts.length;i+=3) {
                long start=workouts[i],end=workouts[i+1],type=workouts[i+2];
                if(start<cutoff || end<=start || end-start>86400 || end>now+60 || (type!=5 && type!=6)) throw new IllegalArgumentException("Invalid workout");
                db.execSQL("INSERT OR REPLACE INTO workout VALUES(?,?,?)",new Object[]{start,end,type});
            }
            if (heart!=null) for(int i=0;i<heart.length;i+=2) {
                if(heart[i]<cutoff || heart[i]>now+60 || heart[i]%60!=0 || heart[i+1]<1 || heart[i+1]>255 || (i>0 && heart[i]<=heart[i-2])) throw new IllegalArgumentException("Invalid heart history");
                db.execSQL("INSERT INTO phone_heart VALUES(?,?)",new Object[]{heart[i],heart[i+1]});
            }
            if(steps!=null)for(int i=0;i<steps.length;i+=3) {
                long start=steps[i],end=steps[i+1],value=steps[i+2];
                if(start<cutoff*1000 || end>now*1000+60000 || end<=start || value<0 || value>Integer.MAX_VALUE || (i>0 && start<steps[i-2]))throw new IllegalArgumentException("Invalid measured steps");
                db.execSQL("INSERT INTO phone_steps VALUES(?,?,?)",new Object[]{start,end,value});
            }
            db.execSQL("INSERT OR REPLACE INTO phone_extra VALUES(1,?)",new Object[]{workouts!=null ? 1:0});
            db.delete("sleep",null,null);
            if (sleep != null) {
                java.util.List<org.pebbleos.bridge.SleepTotals.Span> spans = new java.util.ArrayList<>();
                for (int i=0;i<sleep.length;i+=2) {
                    long start=sleep[i], end=sleep[i+1];
                    if (start < Instant.now().minusSeconds(31L*86400).getEpochSecond() || end<=start || end-start>86400 || end>Instant.now().getEpochSecond()+60) throw new IllegalArgumentException("Invalid sleep interval");
                    spans.add(new org.pebbleos.bridge.SleepTotals.Span(start*1000,end*1000));
                }
                for (var span : org.pebbleos.bridge.SleepTotals.merge(spans)) {
                    ContentValues row = new ContentValues(); row.put("start",span.startMillis()/1000); row.put("end",span.endMillis()/1000);
                    db.insertWithOnConflict("sleep",null,row,SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            ContentValues meta = new ContentValues(); meta.put("id",1); meta.put("synced",synced); meta.put("source",source); meta.put("zone",zone); meta.put("sleep_allowed",sleep != null ? 1:0);
            db.insertWithOnConflict("phone_meta",null,meta,SQLiteDatabase.CONFLICT_REPLACE);
            db.delete("observation", "source LIKE ?", new String[]{"health-connect:%"});
            for (int day = 0; sameZone && day < DAYS; day++) {
                LocalDate date = LocalDate.parse(days.get(day));
                if (date.isAfter(LocalDate.now()) || date.isBefore(LocalDate.now().minusDays(DAYS))) continue;
                for (int metric : new int[]{0,1,2,3,4}) {
                    if(metric<2) try(Cursor local=db.rawQuery("SELECT source FROM observation WHERE day=? AND metric=?",new String[]{date.toString(),Integer.toString(metric)})) {
                        if(local.moveToFirst() && local.getString(0).equals("health-services")) continue;
                    }
                    int index = day * METRICS + metric;
                    if (values[index] < 0 || values[index] > Integer.MAX_VALUE || observed[index] <= 0 ||
                            observed[index] > Instant.now().getEpochSecond() + 60) continue;
                    ContentValues row = new ContentValues(); row.put("day", date.toString()); row.put("metric", metric);
                    row.put("value", values[index]); row.put("observed", observed[index]); row.put("source", "health-connect:" + source);
                    db.insertWithOnConflict("observation", null, row, SQLiteDatabase.CONFLICT_REPLACE);
                }
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
}
