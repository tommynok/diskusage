/*
 * DiskUsage - displays sdcard usage on android.
 * Copyright (C) 2008-2011 Ivan Volosyuk
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 2
 * of the License, or (at your option) any later version.

 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.

 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */

package com.google.android.diskusage.filesystem;

import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.storage.StorageManager;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import com.google.android.diskusage.filesystem.entity.FileSystemEntry;
import com.google.android.diskusage.filesystem.entity.FileSystemPackage;
import com.google.android.diskusage.ui.DiskUsage;
import com.google.android.diskusage.ui.common.ScanProgressDialog;
import com.google.android.diskusage.utils.Logger;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Collects the storage footprint of every installed application.
 *
 * Uses PackageManager.getInstalledPackages(0) instead of UsageStatsManager so
 * rarely-used apps are not omitted. On API 26+, StorageStatsManager provides
 * accurate code/data/cache sizes; without usage access, it degrades gracefully
 * to APK sizes on disk instead of dropping applications.
 */
public class Apps2SDLoader {

  private final DiskUsage diskUsage;
  private CharSequence lastAppName = "";
  private boolean switchToSecondary = true;
  private int numLoadedPackages = 0;

  public Apps2SDLoader(DiskUsage activity) {
    this.diskUsage = activity;
  }

  public FileSystemEntry[] load(final long blockSize) throws Throwable {
    final PackageManager packageManager = diskUsage.getApplicationContext().getPackageManager();
    final List<PackageInfo> packages;
    try {
      packages = packageManager.getInstalledPackages(0);
    } catch (Throwable t) {
      Logger.getLOGGER().e(t, "Apps2SDLoader.load(): cannot list installed packages");
      return new FileSystemEntry[0];
    }
    Logger.getLOGGER().d("Apps2SDLoader.load(): Installed packages = %s", packages.size());

    final Handler handler = diskUsage.handler;
    final int total = packages.size();
    Runnable progressUpdater = new Runnable() {
      @Override
      public void run() {
        ScanProgressDialog dialog = diskUsage.getPersistantState().loading;
        if (dialog != null) {
          if (switchToSecondary) {
            dialog.switchToSecondary();
            switchToSecondary = false;
          }
          dialog.setMax(total);
          final CharSequence appName;
          synchronized (Apps2SDLoader.this) {
            appName = lastAppName;
          }
          dialog.setProgress(numLoadedPackages, appName);
        }
        handler.postDelayed(this, 50);
      }
    };
    handler.post(progressUpdater);

    final ArrayList<FileSystemEntry> entries = new ArrayList<>(total);
    boolean statsAccessDenied = false;

    try {
      for (PackageInfo info : packages) {
        ApplicationInfo metadata = info.applicationInfo;
        if (metadata == null) continue;
        String pkg = info.packageName;
        if (pkg == null) continue;

        final String appName;
        try {
          appName = metadata.loadLabel(packageManager).toString();
        } catch (Throwable t) {
          continue;
        }
        synchronized (this) {
          lastAppName = appName;
        }

        long apkBytes = apkSizeOf(metadata);
        long dataBytes = 0;
        long cacheBytes = 0;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !statsAccessDenied) {
          try {
            long[] stats = queryStorageStats(pkg, apkBytes);
            apkBytes = stats[0];
            dataBytes = stats[1];
            cacheBytes = stats[2];
          } catch (SecurityException e) {
            // Usage access not granted: keep listing apps, only sizes degrade to APK sizes.
            statsAccessDenied = true;
            Logger.getLOGGER().w("Apps2SDLoader.load(): no usage access, falling back to APK sizes");
          } catch (Throwable t) {
            Logger.getLOGGER().d("Apps2SDLoader.load(): no storage stats for %s", pkg);
          }
        }

        if (apkBytes + dataBytes + cacheBytes <= 0) {
          numLoadedPackages++;
          continue;
        }

        FileSystemPackage p = new FileSystemPackage(
            appName, pkg, apkBytes, dataBytes, cacheBytes, metadata.flags);
        p.applyFilter(blockSize);
        entries.add(p);
        numLoadedPackages++;
      }
    } finally {
      handler.removeCallbacks(progressUpdater);
    }

    FileSystemEntry[] result = entries.toArray(new FileSystemEntry[0]);
    Arrays.sort(result, FileSystemEntry.COMPARE);
    return result;
  }

  /** @return {apkBytes, dataBytes, cacheBytes} */
  @RequiresApi(Build.VERSION_CODES.O)
  private long[] queryStorageStats(String pkg, long apkBytes) throws Exception {
    StorageStatsManager manager =
        (StorageStatsManager) diskUsage.getSystemService(Context.STORAGE_STATS_SERVICE);
    if (manager == null) return new long[] {apkBytes, 0, 0};
    StorageStats stats = manager.queryStatsForPackage(
        StorageManager.UUID_DEFAULT, pkg, android.os.Process.myUserHandle());
    return new long[] {
        Math.max(apkBytes, stats.getAppBytes()),
        stats.getDataBytes(),
        stats.getCacheBytes()
    };
  }

  private static long apkSizeOf(@NonNull ApplicationInfo info) {
    long size = 0;
    if (info.sourceDir != null) size += new File(info.sourceDir).length();
    if (info.splitSourceDirs != null) {
      for (String split : info.splitSourceDirs) {
        if (split != null) size += new File(split).length();
      }
    }
    return Math.max(size, 0);
  }
}
