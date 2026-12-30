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

package com.google.android.diskusage.filesystem.mnt;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import com.google.android.diskusage.R;
import com.google.android.diskusage.datasource.PortableFile;
import com.google.android.diskusage.datasource.fast.PortableFileImpl;
import com.google.android.diskusage.utils.Logger;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MountPoint {
  private final String title;
  private final String root;
  private final boolean forceHasApps;

  private static boolean init = false;

  MountPoint(String title, String root, boolean forceHasApps) {
    this.title = title;
    this.root = root;
    this.forceHasApps = forceHasApps;
  }

  public String getRoot() {
    return root;
  }

  public String getTitle() {
    return title;
  }

  public boolean isRootRequired() {
    return false;
  }

  public boolean isDeleteSupported() {
    return true;
  }

  public String getKey() {
    return "storage:" + root;
  }

  public boolean hasApps() {
    return forceHasApps;
  }

  // False for RAM-backed or virtual mounts (tmpfs/ramfs/overlay) that must not
  // count toward storage capacity totals. Overridden by RootMountPoint.
  public boolean isStorageBacked() {
    return true;
  }

  private static List<MountPoint> mountPoints = new ArrayList<>();
  private static Map<String, MountPoint> mountPointForKey = new HashMap<>();

  int getChecksum() {
    return RootMountPoint.checksum;
  }

  public static MountPoint getForKey(Context context, String key) {
    initMountPoints(context);
    MountPoint mountPoint = mountPointForKey.get(key);
    if (mountPoint != null) {
      return mountPoint;
    }
    return RootMountPoint.getForKey(context, key);
  }

  public static List<MountPoint> getMountPoints(Context context) {
    initMountPoints(context);
    RootMountPoint.initMountPoints(context);
    return mountPoints;
  }

  private static void initMountPoints(Context context) {
    if (init) return;
    init = true;

    Set<String> seen = new LinkedHashSet<>();
    List<MountPoint> result = new ArrayList<>();

    // 1. Primary source: StorageManager.getStorageVolumes() includes internal storage,
    //    removable SD cards, and USB OTG drives reliably across modern Android ROMs.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      StorageManager storageManager =
          (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
      if (storageManager != null) {
        for (StorageVolume volume : storageManager.getStorageVolumes()) {
          String state = volume.getState();
          if (!Environment.MEDIA_MOUNTED.equals(state)
              && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
            continue;
          }
          String path = directoryOf(volume);
          if (path == null || !seen.add(VolumePathHelper.canonical(path))) continue;
          boolean primary = volume.isPrimary();
          String description = volume.getDescription(context);
          String title = primary
              ? context.getString(R.string.storage_card)
              : (description != null && description.length() > 0 ? description : path);
          result.add(new MountPoint(title, path, primary));
        }
      }
    }

    // 2. Fallback & completion via getExternalAppFilesDirs().
    for (final PortableFile dir : PortableFileImpl.getExternalAppFilesDirs()) {
      if (dir == null) continue;
      String path = VolumePathHelper.stripAppFilesSuffix(
          dir.getAbsolutePath(), context.getPackageName());
      if (path == null || !seen.add(VolumePathHelper.canonical(path))) continue;
      boolean internal = !dir.isExternalStorageRemovable();
      String title = internal ? context.getString(R.string.storage_card) : path;
      result.add(new MountPoint(title, path, internal));
    }

    // 3. Last-resort fallback for devices without external files dirs (e.g. Android TV).
    if (seen.isEmpty()) {
      File external = Environment.getExternalStorageDirectory();
      if (external != null) {
        result.add(new MountPoint(context.getString(R.string.storage_card),
            external.getAbsolutePath(), true));
      }
    }

    for (MountPoint mountPoint : result) {
      Logger.getLOGGER().d("MountPoint.initMountPoints: %s -> %s (apps=%s)",
          mountPoint.getTitle(), mountPoint.getRoot(), mountPoint.hasApps());
      mountPoints.add(mountPoint);
      mountPointForKey.put(mountPoint.getKey(), mountPoint);
    }
  }

  private static String directoryOf(StorageVolume volume) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      File dir = volume.getDirectory();
      if (dir != null) return dir.getAbsolutePath();
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      String uuid = volume.getUuid();
      if (uuid != null) {
        File byUuid = new File("/storage/" + uuid);
        if (byUuid.isDirectory()) return byUuid.getAbsolutePath();
      }
      if (volume.isPrimary() || volume.isEmulated()) {
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null) return primary.getAbsolutePath();
      }
    }
    return null;
  }

  public static void reset() {
    mountPoints = new ArrayList<>();
    mountPointForKey = new HashMap<>();
    init = false;
    RootMountPoint.reset();
  }
}
