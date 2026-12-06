package com.srvr.mobile;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * Exposes SRVR's built-in asset sounds and user-imported sounds to Android's system Files app
 * (DocumentsUI) with original human-readable filenames and zero extra storage permissions.
 */
public final class SoundDocumentsProvider extends DocumentsProvider {
    static final String AUTHORITY = "com.srvr.mobile.virtumic.documents";
    static final String ROOT_ID = "srvr_sounds";
    static final String DOC_ROOT = "root";
    static final String DOC_BUILTIN = "builtin";
    static final String DOC_IMPORTED = "imported";
    private static final String PREFIX_BUILTIN = "b:";
    private static final String PREFIX_IMPORTED = "i:";
    private static final String TAG = "SRVR-Docs";

    private static final String[] DEFAULT_ROOT_PROJECTION = {
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_MIME_TYPES,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_SUMMARY,
            Root.COLUMN_DOCUMENT_ID
    };

    private static final String[] DEFAULT_DOCUMENT_PROJECTION = {
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE
    };

    @Override public boolean onCreate() {
        return true;
    }

    @Override public Cursor queryRoots(String[] projection) {
        Context ctx = getContext();
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_ROOT_PROJECTION);
        if (ctx == null) return result;
        SoundLibrary lib = SoundLibrary.get(ctx);
        int builtinCount = lib.bundledOnly().size();
        int importedCount = lib.importedOnly().size();

        MatrixCursor.RowBuilder row = result.newRow();
        row.add(Root.COLUMN_ROOT_ID, ROOT_ID);
        row.add(Root.COLUMN_DOCUMENT_ID, DOC_ROOT);
        row.add(Root.COLUMN_TITLE, "SR 音效轮盘");
        row.add(Root.COLUMN_SUMMARY, "内置 " + builtinCount + " · 已导入 " + importedCount);
        row.add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY | Root.FLAG_SUPPORTS_IS_CHILD);
        row.add(Root.COLUMN_MIME_TYPES, "audio/*");
        row.add(Root.COLUMN_ICON, R.drawable.ic_app_logo);
        return result;
    }

    @Override public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("Context unavailable");
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        SoundLibrary lib = SoundLibrary.get(ctx);
        addDocumentRow(result, ctx, lib, documentId);
        return result;
    }

    @Override public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder)
            throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("Context unavailable");
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        SoundLibrary lib = SoundLibrary.get(ctx);

        if (DOC_ROOT.equals(parentDocumentId)) {
            addDirectoryRow(result, DOC_BUILTIN, "内置音效");
            addDirectoryRow(result, DOC_IMPORTED, "已导入音效");
            return result;
        }
        if (DOC_BUILTIN.equals(parentDocumentId)) {
            List<SoundLibrary.Sound> list = lib.bundledOnly();
            for (SoundLibrary.Sound sound : list) {
                addSoundRow(result, ctx, lib, PREFIX_BUILTIN + sound.filename(), sound);
            }
            return result;
        }
        if (DOC_IMPORTED.equals(parentDocumentId)) {
            List<SoundLibrary.Sound> list = lib.importedOnly();
            for (SoundLibrary.Sound sound : list) {
                addSoundRow(result, ctx, lib, PREFIX_IMPORTED + sound.id(), sound);
            }
            return result;
        }
        throw new FileNotFoundException("Unknown directory: " + parentDocumentId);
    }

    @Override public boolean isChildDocument(String parentDocumentId, String documentId) {
        if (DOC_ROOT.equals(parentDocumentId)) {
            return DOC_BUILTIN.equals(documentId)
                    || DOC_IMPORTED.equals(documentId)
                    || (documentId != null && (documentId.startsWith(PREFIX_BUILTIN) || documentId.startsWith(PREFIX_IMPORTED)));
        }
        if (DOC_BUILTIN.equals(parentDocumentId)) {
            return documentId != null && documentId.startsWith(PREFIX_BUILTIN);
        }
        if (DOC_IMPORTED.equals(parentDocumentId)) {
            return documentId != null && documentId.startsWith(PREFIX_IMPORTED);
        }
        return false;
    }

    @Override public String getDocumentType(String documentId) throws FileNotFoundException {
        if (DOC_ROOT.equals(documentId) || DOC_BUILTIN.equals(documentId) || DOC_IMPORTED.equals(documentId)) {
            return Document.MIME_TYPE_DIR;
        }
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("Context unavailable");
        SoundLibrary.Sound sound = resolveSound(SoundLibrary.get(ctx), documentId);
        if (sound == null) throw new FileNotFoundException("Sound not found: " + documentId);
        return mimeForFilename(sound.filename());
    }

    @Override public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        if (mode != null && mode.contains("w")) {
            throw new FileNotFoundException("Read-only sound storage");
        }
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("Context unavailable");
        SoundLibrary lib = SoundLibrary.get(ctx);
        SoundLibrary.Sound sound = resolveSound(lib, documentId);
        if (sound == null) throw new FileNotFoundException("Sound not found: " + documentId);

        if (!sound.bundled()) {
            File file = lib.file(sound);
            if (!file.isFile()) throw new FileNotFoundException("Imported file missing");
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        // Materialize bundled asset on demand into cache so Files app / external players get a seekable FD.
        File cacheDir = new File(ctx.getCacheDir(), "doc_builtin");
        if (!cacheDir.isDirectory() && !cacheDir.mkdirs()) {
            throw new FileNotFoundException("Cannot prepare asset cache");
        }
        File cached = new File(cacheDir, sound.filename());
        if (!cached.isFile() || cached.length() == 0) {
            File tmp = new File(cacheDir, sound.filename() + ".tmp");
            try (InputStream in = ctx.getAssets().open(sound.assetPath());
                    FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            } catch (IOException e) {
                if (tmp.exists()) tmp.delete();
                Log.w(TAG, "Failed extracting asset " + sound.assetPath(), e);
                throw new FileNotFoundException("Cannot read bundled asset: " + sound.filename());
            }
            if (!tmp.renameTo(cached)) {
                if (tmp.exists()) tmp.delete();
                throw new FileNotFoundException("Cannot finalize cached asset");
            }
        }
        return ParcelFileDescriptor.open(cached, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private void addDocumentRow(MatrixCursor cursor, Context ctx, SoundLibrary lib, String documentId)
            throws FileNotFoundException {
        if (DOC_ROOT.equals(documentId)) {
            addDirectoryRow(cursor, DOC_ROOT, "SR 音效轮盘");
            return;
        }
        if (DOC_BUILTIN.equals(documentId)) {
            addDirectoryRow(cursor, DOC_BUILTIN, "内置音效");
            return;
        }
        if (DOC_IMPORTED.equals(documentId)) {
            addDirectoryRow(cursor, DOC_IMPORTED, "已导入音效");
            return;
        }
        SoundLibrary.Sound sound = resolveSound(lib, documentId);
        if (sound == null) throw new FileNotFoundException("Unknown document: " + documentId);
        addSoundRow(cursor, ctx, lib, documentId, sound);
    }

    private void addDirectoryRow(MatrixCursor cursor, String docId, String displayName) {
        MatrixCursor.RowBuilder row = cursor.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, docId);
        row.add(Document.COLUMN_DISPLAY_NAME, displayName);
        row.add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR);
        row.add(Document.COLUMN_FLAGS, 0);
        row.add(Document.COLUMN_SIZE, null);
        row.add(Document.COLUMN_LAST_MODIFIED, System.currentTimeMillis());
    }

    private void addSoundRow(MatrixCursor cursor, Context ctx, SoundLibrary lib,
            String docId, SoundLibrary.Sound sound) {
        long size = 0;
        long modified = 0;
        if (sound.bundled()) {
            size = bundledAssetSize(ctx, sound.assetPath());
        } else {
            File file = lib.file(sound);
            if (file.isFile()) {
                size = file.length();
                modified = file.lastModified();
            }
        }
        MatrixCursor.RowBuilder row = cursor.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, docId);
        row.add(Document.COLUMN_DISPLAY_NAME, sound.filename());
        row.add(Document.COLUMN_MIME_TYPE, mimeForFilename(sound.filename()));
        row.add(Document.COLUMN_FLAGS, 0);
        row.add(Document.COLUMN_SIZE, size > 0 ? size : null);
        row.add(Document.COLUMN_LAST_MODIFIED, modified > 0 ? modified : null);
    }

    private static long bundledAssetSize(Context ctx, String assetPath) {
        try (AssetFileDescriptor afd = ctx.getAssets().openFd(assetPath)) {
            long len = afd.getLength();
            if (len >= 0) return len;
        } catch (IOException ignored) {
            // Compressed assets fall back to stream skip/count only if needed; omit slow full read during list.
        }
        return -1;
    }

    private static SoundLibrary.Sound resolveSound(SoundLibrary lib, String documentId) {
        if (documentId == null) return null;
        if (documentId.startsWith(PREFIX_BUILTIN)) {
            String filename = documentId.substring(PREFIX_BUILTIN.length());
            for (SoundLibrary.Sound s : lib.bundledOnly()) {
                if (filename.equals(s.filename())) return s;
            }
            return null;
        }
        if (documentId.startsWith(PREFIX_IMPORTED)) {
            String id = documentId.substring(PREFIX_IMPORTED.length());
            for (SoundLibrary.Sound s : lib.importedOnly()) {
                if (id.equals(s.id())) return s;
            }
            return null;
        }
        return null;
    }

    private static String mimeForFilename(String filename) {
        int dot = filename == null ? -1 : filename.lastIndexOf('.');
        String ext = dot > 0 ? filename.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        return switch (ext) {
            case "wav" -> "audio/wav";
            case "mp3" -> "audio/mpeg";
            case "m4a" -> "audio/mp4";
            case "aac" -> "audio/aac";
            case "flac" -> "audio/flac";
            case "ogg" -> "audio/ogg";
            case "opus" -> "audio/opus";
            default -> "audio/*";
        };
    }
}
