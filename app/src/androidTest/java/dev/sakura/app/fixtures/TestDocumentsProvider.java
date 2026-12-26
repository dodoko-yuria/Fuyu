package dev.sakura.app.fixtures;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Test APK only. Java keeps the standalone provider process independent of the target APK's Kotlin runtime. */
public final class TestDocumentsProvider extends ContentProvider {
    private File directory;
    private int childQueries;
    private boolean failWrite;
    private static final String[] COLUMNS = {
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_FLAGS, "queries"
    };

    @Override public boolean onCreate() {
        try {
            directory = new File(getContext().getCacheDir(), "fixture-documents").getCanonicalFile();
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
        directory.mkdirs();
        return true;
    }

    private File file(String id) {
        if ("root".equals(id)) return directory;
        try {
            File result = new File(directory, id).getCanonicalFile();
            if (!result.getPath().startsWith(directory.getCanonicalPath() + File.separator))
                throw new IllegalArgumentException("Invalid document ID");
            return result;
        } catch (IOException error) {
            throw new IllegalArgumentException(error);
        }
    }

    private String id(File file) {
        return file.equals(directory) ? "root" : file.getPath().substring(directory.getPath().length() + 1);
    }

    private void row(MatrixCursor cursor, File file, String documentId) {
        Map<String, Object> values = new HashMap<>();
        values.put(Document.COLUMN_DOCUMENT_ID, documentId);
        values.put(Document.COLUMN_DISPLAY_NAME, file.getName());
        values.put(Document.COLUMN_MIME_TYPE, file.isDirectory() ? Document.MIME_TYPE_DIR : "application/octet-stream");
        values.put(Document.COLUMN_SIZE, file.length());
        values.put(Document.COLUMN_FLAGS, Document.FLAG_SUPPORTS_WRITE | Document.FLAG_SUPPORTS_DELETE |
            Document.FLAG_SUPPORTS_RENAME | (file.isDirectory() ? Document.FLAG_DIR_SUPPORTS_CREATE : 0));
        values.put("queries", childQueries);
        Object[] record = new Object[cursor.getColumnCount()];
        String[] columns = cursor.getColumnNames();
        for (int i = 0; i < columns.length; i++) record[i] = values.get(columns[i]);
        cursor.addRow(record);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String documentId = DocumentsContract.getDocumentId(uri);
        MatrixCursor cursor = new MatrixCursor(projection == null ? COLUMNS : projection);
        if ("children".equals(uri.getLastPathSegment())) {
            childQueries++;
            File[] files = file(documentId).listFiles();
            if (files != null) for (File child : files) row(cursor, child, id(child));
        } else if ("__stats__".equals(documentId)) {
            row(cursor, directory, documentId);
        } else {
            File found = file(documentId);
            if (found.exists()) row(cursor, found, documentId);
        }
        return cursor;
    }

    @Override public String getType(Uri uri) {
        return file(DocumentsContract.getDocumentId(uri)).isDirectory() ? Document.MIME_TYPE_DIR : "application/octet-stream";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode.contains("w") && failWrite) {
            failWrite = false;
            throw new FileNotFoundException("Injected write failure");
        }
        return ParcelFileDescriptor.open(file(DocumentsContract.getDocumentId(uri)), ParcelFileDescriptor.parseMode(mode));
    }

    @SuppressWarnings("deprecation")
    @Override public Bundle call(String method, String arg, Bundle extras) {
        Uri uri = extras.getParcelable("uri");
        String documentId = DocumentsContract.getDocumentId(uri);
        Bundle result = new Bundle();
        if ("android:findDocumentPath".equals(method)) {
            java.util.List<String> path = new java.util.ArrayList<>();
            path.add("root");
            if (!"root".equals(documentId)) {
                String prefix = "";
                for (String part : documentId.split("/")) {
                    prefix = prefix.isEmpty() ? part : prefix + "/" + part;
                    path.add(prefix);
                }
            }
            result.putParcelable("result", new DocumentsContract.Path("fixture", path));
        } else if ("android:deleteDocument".equals(method)) {
            deleteDocument(documentId);
        } else if ("android:createDocument".equals(method)) {
            String name = extras.getString(Document.COLUMN_DISPLAY_NAME);
            validateName(name);
            File created = new File(file(documentId), name);
            if (created.exists()) throw new IllegalStateException("Already exists");
            try {
                boolean made = Document.MIME_TYPE_DIR.equals(extras.getString(Document.COLUMN_MIME_TYPE))
                    ? created.mkdir() : created.createNewFile();
                if (!made) throw new IllegalStateException("Cannot create document");
            } catch (IOException error) {
                throw new IllegalStateException(error);
            }
            result.putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, id(created)));
        } else if ("android:renameDocument".equals(method)) {
            String name = extras.getString(Document.COLUMN_DISPLAY_NAME);
            validateName(name);
            File original = file(documentId);
            File renamed = new File(original.getParentFile(), name);
            if (!original.equals(renamed) && (renamed.exists() || !original.renameTo(renamed)))
                throw new IllegalStateException("Cannot rename document");
            result.putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, id(renamed)));
        } else {
            throw new IllegalArgumentException("Unsupported test operation");
        }
        return result;
    }

    private void validateName(String name) {
        if (name == null || name.contains("/") || ".".equals(name) || "..".equals(name))
            throw new IllegalArgumentException("Invalid name");
    }

    private void deleteRecursively(File target) {
        File[] children = target.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
        if (!target.delete() && target.exists()) throw new IllegalStateException("Cannot delete document");
    }

    private void deleteDocument(String documentId) {
        if ("__reset__".equals(documentId)) {
            File[] files = directory.listFiles();
            if (files != null) for (File child : files) deleteRecursively(child);
            childQueries = 0;
            failWrite = false;
        } else if ("__fail_write__".equals(documentId)) {
            failWrite = true;
        } else {
            deleteRecursively(file(documentId));
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
    @Override public int delete(Uri uri, String selection, String[] args) {
        deleteDocument(DocumentsContract.getDocumentId(uri));
        return 1;
    }
}
