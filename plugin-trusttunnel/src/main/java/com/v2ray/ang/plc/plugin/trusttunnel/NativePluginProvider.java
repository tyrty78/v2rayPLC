package com.v2ray.ang.plc.plugin.trusttunnel;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.io.File;

/**
 * SagerNet-compatible native plugin entry point.
 * Calling "sagernet:getExecutable" returns the absolute path of the executable
 * TrustTunnel client binary packaged in nativeLibraryDir.
 */
public class NativePluginProvider extends ContentProvider {

    private static final String METHOD_GET_EXECUTABLE = "sagernet:getExecutable";
    private static final String EXTRA_ENTRY = "io.nekohasekai.sagernet.plugin.EXTRA_ENTRY";
    private static final String EXECUTABLE_NAME = "libttclient.so";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (METHOD_GET_EXECUTABLE.equals(method)) {
            File executable = new File(getContext().getApplicationInfo().nativeLibraryDir, EXECUTABLE_NAME);
            Bundle result = new Bundle();
            result.putString(EXTRA_ENTRY, executable.getAbsolutePath());
            return result;
        }
        return null;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}