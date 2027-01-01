package org.ecangi.agent.e2e;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Arrays;

/**
 * Files behind the same calls a document app answers (list, create, open, delete), and a switch that makes it fail
 * the way an offline cloud app does. It runs in the test package's own process, so everything crosses Android's binder.
 * Java on purpose: the test package has no Kotlin library of its own.
 */
public class FakeDocuments extends ContentProvider {
    public static final String AUTHORITY = "org.ecangi.agent.test.documents";

    public static Uri tree(String name) { return DocumentsContract.buildTreeDocumentUri(AUTHORITY, name); }
    public static Uri document(String name) { return DocumentsContract.buildDocumentUri(AUTHORITY, name); }

    /** Kept here so that the sending side stays open. */
    private ParcelFileDescriptor[] waiting;

    private File file(String id) { return new File(getContext().getFilesDir(), "documents/" + id); }
    private File offline() { return new File(getContext().getFilesDir(), "documents-offline"); }

    private static void wipe(File f) {
        File[] inside = f.listFiles();
        if (inside != null) for (File each : inside) wipe(each);
        f.delete();
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] columns, String s, String[] a, String o) {
        if (offline().exists()) throw new IllegalStateException("provider is offline");
        if (!DocumentsContract.isTreeUri(uri)) {
            // One shared file: its name, and its size as far as this app knows it.
            File one = file(DocumentsContract.getDocumentId(uri));
            MatrixCursor row = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            row.addRow(new Object[]{one.getName(), one.length() > 0 ? one.length() : null});
            return row;
        }
        MatrixCursor rows = new MatrixCursor(new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME});
        String root = DocumentsContract.getTreeDocumentId(uri);
        String[] names = file(root).list();
        if (names != null) {
            Arrays.sort(names);
            for (String name : names) rows.addRow(new Object[]{root + "/" + name, name});
        }
        return rows;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (offline().exists()) throw new FileNotFoundException("provider is offline");
        File f = file(DocumentsContract.getDocumentId(uri));
        if (f.getName().startsWith("never-")) {
            // A cloud file that announces itself and then never sends a byte.
            try { return (waiting = ParcelFileDescriptor.createPipe())[0]; } catch (IOException e) { throw new IllegalStateException(e); }
        }
        f.getParentFile().mkdirs();
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode));
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        try {
            switch (method) {
                case "test:wipe": wipe(file("")); offline().delete(); return out;
                case "test:offline": if ("1".equals(arg)) offline().createNewFile(); else offline().delete(); return out;
                default:
            }
            Uri uri = extras.getParcelable("uri");
            String id = DocumentsContract.getDocumentId(uri);
            if (method.equals("android:createDocument")) {
                String child = id + "/" + extras.getString(Document.COLUMN_DISPLAY_NAME);
                file(child).getParentFile().mkdirs();
                file(child).createNewFile();
                out.putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, child));
                return out;
            }
            if (method.equals("android:deleteDocument") && file(id).delete()) return out;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException(method);
    }

    @Override public String getType(Uri uri) {
        return DocumentsContract.getDocumentId(uri).endsWith("/Contract") ? "application/pdf" : "application/octet-stream";
    }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
