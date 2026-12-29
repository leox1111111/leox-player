package pl.leox.media;

import android.app.ActivityManager;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.database.DatabaseErrorHandler;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Wejście dla Jarvisa: steruje biblioteką w tle, bez otwierania okna odtwarzacza.
 * Przyjmuje polecenia tylko od aplikacji pl.jarvis.app podpisanej kluczem Jarvisa.
 * Działa w osobnym procesie, bo dwie kopie SQLite w jednym procesie mogą uszkodzić bazę.
 */
public class LeoxJarvis extends ContentProvider {
    static final String JARVIS = "pl.jarvis.app";
    static final String KLUCZ = "41e9560dc88edfe5ef74846dda8f92966522c5a1e246f6a85732b4543c88eac9";
    static final String USLUGA = "pl.leox.leoxplayer.ServiceLeoxplayer";
    static final int SVC_PORT = 17401, APP_PORT = 17402;
    static final String POLA = "SELECT t.path,t.title,t.artist,t.album,t.duration FROM ";

    /** Błąd, którego treść ma zobaczyć człowiek. */
    static class Blad extends Exception {
        Blad(String s) { super(s); }
    }

    @Override public boolean onCreate() { return true; }

    @Override public synchronized Bundle call(String method, String arg, Bundle extras) {
        if (!allowed()) throw new SecurityException("Tylko dla Jarvisa");
        JSONObject r;
        long id = Binder.clearCallingIdentity();
        try {
            r = run(method, new JSONObject(arg == null || arg.isEmpty() ? "{}" : arg));
        } catch (Blad e) {
            r = error(e.getMessage());
        } catch (Exception e) {
            r = error("Odtwarzacz nie wykonał polecenia: " + e.getMessage());
        } finally {
            Binder.restoreCallingIdentity(id);
        }
        Bundle b = new Bundle();
        b.putString("wynik", r.toString());
        return b;
    }

    static JSONObject error(String s) {
        try { return new JSONObject().put("blad", s); } catch (JSONException e) { return new JSONObject(); }
    }

    @SuppressWarnings("deprecation")
    boolean allowed() {
        if (!JARVIS.equals(getCallingPackage())) return false;
        try {
            PackageManager pm = getContext().getPackageManager();
            Signature[] s;
            if (Build.VERSION.SDK_INT >= 28) {
                PackageInfo i = pm.getPackageInfo(JARVIS, PackageManager.GET_SIGNING_CERTIFICATES);
                s = i.signingInfo.getApkContentsSigners();
            } else {
                s = pm.getPackageInfo(JARVIS, PackageManager.GET_SIGNATURES).signatures;
            }
            if (s == null || s.length != 1) return false;
            StringBuilder h = new StringBuilder();
            for (byte x : MessageDigest.getInstance("SHA-256").digest(s[0].toByteArray())) h.append(String.format("%02x", x));
            return KLUCZ.contentEquals(h);
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------ polecenia
    JSONObject run(String m, JSONObject a) throws Exception {
        SQLiteDatabase db = open();
        try {
            String song = a.optString("utwor").trim(), list = a.optString("playlista").trim();
            switch (m) {
                case "playlisty": return new JSONObject().put("playlisty", playlists(db));
                case "szukaj": {
                    List<String[]> t = list.isEmpty() ? find(db, song) : filter(tracksOf(db, playlist(db, list)[0]), song);
                    return new JSONObject().put("razem", t.size()).put("utwory", names(t, 40));
                }
                case "graj": return play(db, song, list, a.optBoolean("losowo"));
                case "nowa_playlista": {
                    if (list.isEmpty()) throw new Blad("Podaj nazwę playlisty");
                    for (String[] p : rows(db, "SELECT id,name FROM playlists"))
                        if (norm(p[1]).equals(norm(list))) throw new Blad("Taka playlista już jest: " + p[1]);
                    db.execSQL("INSERT INTO playlists(name) VALUES(?)", new Object[]{list});
                    return done("Utworzono playlistę: " + list);
                }
                case "usun_playliste": {
                    String[] p = playlist(db, list);
                    db.beginTransaction();
                    try {
                        db.execSQL("DELETE FROM playlist_tracks WHERE playlist_id=?", new Object[]{p[0]});
                        db.execSQL("DELETE FROM playlists WHERE id=?", new Object[]{p[0]});
                        db.setTransactionSuccessful();
                    } finally { db.endTransaction(); }
                    return done("Usunięto playlistę: " + p[1] + ". Pliki z muzyką zostały.");
                }
                case "dodaj": {
                    String[] p = playlist(db, list), t = one(find(db, song), song);
                    if (!rows(db, "SELECT path FROM playlist_tracks WHERE playlist_id=? AND path=?", p[0], t[0]).isEmpty())
                        throw new Blad("Ten utwór już jest na playliście " + p[1]);
                    db.execSQL("INSERT INTO playlist_tracks SELECT ?,?,COALESCE(MAX(pos),-1)+1 FROM playlist_tracks WHERE playlist_id=?",
                            new Object[]{Long.valueOf(p[0]), t[0], Long.valueOf(p[0])});
                    return done("Dodano do playlisty " + p[1] + ": " + name(t));
                }
                case "zdejmij": {
                    String[] p = playlist(db, list), t = one(filter(tracksOf(db, p[0]), song), song);
                    db.execSQL("DELETE FROM playlist_tracks WHERE playlist_id=? AND path=?", new Object[]{Long.valueOf(p[0]), t[0]});
                    return done("Zdjęto z playlisty " + p[1] + ": " + name(t));
                }
                case "ulubione": {
                    boolean on = a.optBoolean("dodaj", true);
                    String[] t = one(find(db, song), song);
                    if (on) db.execSQL("INSERT OR IGNORE INTO favorites VALUES(?,?)", new Object[]{t[0], System.currentTimeMillis() / 1000.0});
                    else db.execSQL("DELETE FROM favorites WHERE path=?", new Object[]{t[0]});
                    return done((on ? "Dodano do ulubionych: " : "Usunięto z ulubionych: ") + name(t));
                }
                case "usun_plik": return deleteFile(db, one(find(db, song), song));
                case "sprawdz": {                  // co dokładnie zostałoby usunięte, do pytania „czy na pewno”
                    if (song.isEmpty()) return new JSONObject().put("ok", "playlista " + playlist(db, list)[1]);
                    return new JSONObject().put("ok", "plik " + name(one(find(db, song), song)));
                }
                default: throw new Blad("Odtwarzacz nie zna tego polecenia");
            }
        } finally { db.close(); }
    }

    JSONObject done(String s) throws JSONException {
        udp(new JSONObject().put("event", "library"), APP_PORT);   // otwarte okno odświeży listę
        return new JSONObject().put("ok", s);
    }

    JSONObject deleteFile(SQLiteDatabase db, String[] t) throws Exception {
        File f = new File(t[0]);
        if (f.exists() && !f.delete()) throw new Blad("Android nie pozwolił usunąć pliku: " + name(t));
        String base = t[0].replaceFirst("\\.[^./]*$", "");
        new File(base + ".jpg").delete();
        new File(base + ".png").delete();
        db.beginTransaction();
        try {
            for (String x : new String[]{"tracks", "favorites", "playlist_tracks", "positions", "history", "stats"})
                db.execSQL("DELETE FROM " + x + " WHERE path=?", new Object[]{t[0]});
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        return done("Usunięto plik z telefonu: " + name(t));
    }

    JSONObject play(SQLiteDatabase db, String song, String list, boolean shuffle) throws Exception {
        String what;
        List<String[]> t;
        if (!list.isEmpty()) {
            String[] p = playlist(db, list);
            t = tracksOf(db, p[0]);
            if (!song.isEmpty()) t = filter(t, song);
            what = "playlista " + p[1];
        } else {
            t = song.isEmpty() ? rows(db, POLA + "tracks t ORDER BY t.artist COLLATE NOCASE, t.title COLLATE NOCASE") : find(db, song);
            what = t.size() == 1 ? name(t.get(0)) : song.isEmpty() ? "cała biblioteka" : song + " (" + t.size() + ")";
        }
        if (t.isEmpty()) throw new Blad(list.isEmpty() ? "Nie ma takiego utworu w odtwarzaczu" : "Na tej playliście nic nie znaleziono");
        if (shuffle) Collections.shuffle(t);
        JSONArray q = new JSONArray();
        for (String[] x : t) q.put(new JSONArray().put(x[0]).put(x[1]).put(x[2]).put(x[3]).put(x[4] == null ? 0 : Double.parseDouble(x[4])));
        if (!service()) throw new Blad("Android nie pozwolił włączyć odtwarzacza w tle. Otwórz raz Lighting Star i spróbuj ponownie");
        File f = new File(getContext().getFilesDir(), "kolejka.json"), tmp = new File(f.getPath() + ".jarvis");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(q.toString().getBytes("UTF-8")); }
        if (!tmp.renameTo(f)) throw new Blad("Nie udało się zapisać kolejki");
        udp(new JSONObject().put("event", "queue").put("queue_file", f.getPath()), APP_PORT);
        udp(new JSONObject().put("cmd", "play").put("queue_file", f.getPath()).put("index", 0), SVC_PORT);
        return new JSONObject().put("ok", "Włączono: " + what);
    }

    // ------------------------------------------------------------ biblioteka
    SQLiteDatabase open() throws Blad {
        File f = new File(getContext().getFilesDir(), "library.db");
        if (!f.exists()) throw new Blad("Otwórz najpierw Lighting Star, żeby wczytał muzykę");
        // Domyślna obsługa błędów Androida kasuje uszkodzoną bazę. Tu niczego nie kasujemy.
        DatabaseErrorHandler keep = new DatabaseErrorHandler() {
            @Override public void onCorruption(SQLiteDatabase d) { }
        };
        int flags = SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS;
        if (Build.VERSION.SDK_INT >= 28) {
            return SQLiteDatabase.openDatabase(f, new SQLiteDatabase.OpenParams.Builder()
                    .setOpenFlags(flags).setErrorHandler(keep).setJournalMode("DELETE").build());
        }
        return SQLiteDatabase.openDatabase(f.getPath(), null, flags, keep);
    }

    static List<String[]> rows(SQLiteDatabase db, String sql, String... args) {
        List<String[]> r = new ArrayList<String[]>();
        Cursor c = db.rawQuery(sql, args);
        try {
            while (c.moveToNext()) {
                String[] x = new String[c.getColumnCount()];
                for (int i = 0; i < x.length; i++) x[i] = c.getString(i);
                r.add(x);
            }
        } finally { c.close(); }
        return r;
    }

    static JSONArray playlists(SQLiteDatabase db) throws JSONException {
        JSONArray a = new JSONArray();
        for (String[] p : rows(db, "SELECT p.name,COUNT(t.path) FROM playlists p LEFT JOIN playlist_tracks pt ON pt.playlist_id=p.id "
                + "LEFT JOIN tracks t ON t.path=pt.path GROUP BY p.id ORDER BY p.name COLLATE NOCASE"))
            a.put(new JSONObject().put("nazwa", p[0]).put("utworow", Integer.parseInt(p[1])));
        return a;
    }

    static String[] playlist(SQLiteDatabase db, String name) throws Blad {
        String n = norm(name);
        if (n.isEmpty()) throw new Blad("Podaj nazwę playlisty");
        List<String[]> near = new ArrayList<String[]>();
        for (String[] p : rows(db, "SELECT id,name FROM playlists")) {
            if (norm(p[1]).equals(n)) return p;
            if (norm(p[1]).contains(n)) near.add(p);
        }
        if (near.size() == 1) return near.get(0);
        if (near.isEmpty()) throw new Blad("Nie ma playlisty: " + name);
        StringBuilder s = new StringBuilder("Pasuje kilka playlist, podaj dokładną nazwę: ");
        for (int i = 0; i < near.size() && i < 8; i++) s.append(i > 0 ? "; " : "").append(near.get(i)[1]);
        throw new Blad(s.toString());
    }

    static List<String[]> tracksOf(SQLiteDatabase db, String id) {
        return rows(db, POLA + "playlist_tracks pt JOIN tracks t ON t.path=pt.path WHERE pt.playlist_id=CAST(? AS INTEGER) ORDER BY pt.pos", id);
    }

    static List<String[]> find(SQLiteDatabase db, String q) throws Blad {
        if (norm(q).isEmpty()) throw new Blad("Podaj tytuł albo wykonawcę");
        return filter(rows(db, POLA + "tracks t ORDER BY t.artist COLLATE NOCASE, t.title COLLATE NOCASE"), q);
    }

    /** Utwory zawierające wszystkie słowa; gdy tytuł zgadza się dokładnie, tylko one. */
    static List<String[]> filter(List<String[]> all, String q) {
        String n = norm(q);
        if (n.isEmpty()) return all;
        List<String[]> r = new ArrayList<String[]>(), exact = new ArrayList<String[]>();
        for (String[] t : all) {
            String title = norm(t[1]), artist = norm(t[2]), s = title + " " + artist + " " + norm(t[3]);
            boolean ok = true;
            for (String w : n.split(" ")) ok &= s.contains(w);
            if (ok) r.add(t);
            if (n.equals(title) || n.equals(title + " " + artist) || n.equals(artist + " " + title)) exact.add(t);
        }
        return exact.isEmpty() ? r : exact;
    }

    static String[] one(List<String[]> t, String q) throws Blad {
        if (t.size() == 1 && !norm(q).isEmpty()) return t.get(0);
        if (norm(q).isEmpty()) throw new Blad("Podaj tytuł utworu");
        if (t.isEmpty()) throw new Blad("Nie znaleziono utworu: " + q);
        StringBuilder s = new StringBuilder("Pasuje kilka utworów, podaj tytuł i wykonawcę: ");
        for (int i = 0; i < t.size() && i < 8; i++) s.append(i > 0 ? "; " : "").append(name(t.get(i)));
        throw new Blad(s.toString());
    }

    static String name(String[] t) {
        return (t[1] == null ? "?" : t[1]) + (t[2] == null || t[2].isEmpty() ? "" : " - " + t[2]);
    }

    static JSONArray names(List<String[]> t, int max) {
        JSONArray a = new JSONArray();
        for (int i = 0; i < t.size() && i < max; i++) a.put(name(t.get(i)));
        return a;
    }

    static String norm(String s) {
        if (s == null) return "";
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT).replace('\u0142', 'l'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    // ------------------------------------------------------------ usługa odtwarzania
    static void udp(JSONObject m, int port) {
        try (DatagramSocket s = new DatagramSocket()) {
            byte[] b = m.toString().getBytes("UTF-8");
            s.send(new DatagramPacket(b, b.length, InetAddress.getByName("127.0.0.1"), port));
        } catch (IOException e) { }
    }

    @SuppressWarnings("deprecation")
    boolean running() {
        ActivityManager am = (ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo i : am.getRunningServices(100))
            if (USLUGA.equals(i.service.getClassName())) return true;
        return false;
    }

    /** Czeka, aż usługa odpowie na „ping”. Gdy nie działa, uruchamia ją. */
    boolean service() {
        if (!running()) {
            try {
                Class.forName(USLUGA).getMethod("start", Context.class, String.class).invoke(null, getContext(), "");
            } catch (Exception e) { return false; }
        }
        try (DatagramSocket s = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            s.setSoTimeout(400);
            byte[] b = new JSONObject().put("cmd", "ping").put("port", s.getLocalPort()).toString().getBytes("UTF-8");
            for (int i = 0; i < 30; i++) {
                s.send(new DatagramPacket(b, b.length, InetAddress.getByName("127.0.0.1"), SVC_PORT));
                try {
                    s.receive(new DatagramPacket(new byte[64], 64));
                    return true;
                } catch (IOException e) { Thread.sleep(50); }
            }
        } catch (Exception e) { }
        return false;
    }

    // Zwykły dostęp do danych jest wyłączony.
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
