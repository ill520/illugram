// SPDX-License-Identifier: GPL-2.0-or-later
package org.fluxgram.upgrade;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Synthetic, read-only document for the test runner. No storage or file paths are exposed. */
public final class FixtureProvider extends ContentProvider {
  static final Uri SAMPLE = Uri.parse("content://org.fluxgram.upgrade.fixture/sample.json");

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public String getType(Uri uri) {
    return SAMPLE.equals(uri) ? "application/json" : null;
  }

  @Override
  public AssetFileDescriptor openAssetFile(Uri uri, String mode) throws FileNotFoundException {
    if (!SAMPLE.equals(uri) || !"r".equals(mode)) throw new FileNotFoundException();
    if (getContext()
            .getPackageManager()
            .checkSignatures(Binder.getCallingUid(), android.os.Process.myUid())
        != PackageManager.SIGNATURE_MATCH) throw new SecurityException("Test signer required");
    try {
      return getContext().getAssets().openFd("sample.json");
    } catch (IOException e) {
      throw new FileNotFoundException("Missing uncompressed sample");
    }
  }

  @Override
  public Cursor query(Uri uri, String[] fields, String selection, String[] args, String sort) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Uri insert(Uri uri, ContentValues values) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int update(Uri uri, ContentValues values, String selection, String[] args) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int delete(Uri uri, String selection, String[] args) {
    throw new UnsupportedOperationException();
  }
}
