package com.google.android.diskusage.utils;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.google.android.diskusage.BuildConfig;
import com.google.android.diskusage.R;
import com.google.android.diskusage.porter.PorterClient;
import com.google.android.diskusage.ui.PrivilegesDialog;

/**
 * Collects compact diagnostic information (device, privileges, last scan backend,
 * UID/mount-namespace info from libscan.so stderr, and errors) so users can copy
 * and paste it directly into a bug report without needing ADB or external scripts.
 */
public final class DiagnosticsHelper {

  private static volatile String lastScanRoot = "none";
  private static volatile boolean lastScanRootRequired = false;
  private static volatile String lastScanBackend = "none";
  private static volatile String lastScanStderr = "";
  private static volatile String lastScanError = "";
  private static volatile String lastScanStats = "";
  private static volatile long lastScanDurationMs = -1;

  private DiagnosticsHelper() {}

  public static void recordScanStart(String root, boolean rootRequired) {
    lastScanRoot = root != null ? root : "null";
    lastScanRootRequired = rootRequired;
    lastScanBackend = "starting";
    lastScanStderr = "";
    lastScanError = "";
    lastScanStats = "";
    lastScanDurationMs = -1;
  }

  public static void recordScanBackend(String backend) {
    if (backend != null && !backend.isEmpty()) {
      lastScanBackend = backend;
    }
  }

  public static void recordScanStderr(String stderr) {
    if (stderr == null) {
      lastScanStderr = "";
      return;
    }
    String clean = stderr.trim().replace("\r", "");
    if (clean.length() > 300) {
      clean = clean.substring(0, 300) + "...";
    }
    lastScanStderr = clean;
  }

  public static void recordScanError(String error) {
    if (error == null) {
      lastScanError = "";
      return;
    }
    String clean = error.trim().replace("\r", "");
    if (clean.length() > 300) {
      clean = clean.substring(0, 300) + "...";
    }
    lastScanError = clean;
  }

  public static void recordScanFinished(long durationMs, String statsSummary) {
    lastScanDurationMs = durationMs;
    lastScanStats = statsSummary != null ? statsSummary : "";
  }

  public static String formatBytes(long bytes) {
    if (bytes < 0) bytes = 0;
    if (bytes >= 1024L * 1024L * 1024L) {
      return String.format(java.util.Locale.US, "%.1fGiB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
    if (bytes >= 1024L * 1024L) {
      return String.format(java.util.Locale.US, "%.1fMiB", bytes / (1024.0 * 1024.0));
    }
    if (bytes >= 1024L) {
      return String.format(java.util.Locale.US, "%dKiB", bytes / 1024L);
    }
    return bytes + "B";
  }

  @NonNull
  public static String buildReport(@NonNull Context context) {
    StringBuilder sb = new StringBuilder();
    sb.append("DiskUsage Diagnostics\n");
    sb.append("App: ").append(BuildConfig.VERSION_NAME)
        .append(" (code=").append(BuildConfig.VERSION_CODE)
        .append(", pkg=").append(BuildConfig.APPLICATION_ID).append(")\n");

    String abi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0)
        ? Build.SUPPORTED_ABIS[0] : "unknown";
    sb.append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
        .append(" | Android ").append(Build.VERSION.RELEASE)
        .append(" (SDK ").append(Build.VERSION.SDK_INT).append(", ").append(abi).append(")\n");

    boolean allFiles = PrivilegesDialog.hasAllFilesAccess(context);
    boolean usage = PrivilegesDialog.hasUsageAccess(context);
    sb.append("Perms: allFiles=").append(allFiles)
        .append(", usageStats=").append(usage).append("\n");

    boolean rootGranted = DeviceHelper.isDeviceRooted();
    boolean shizukuGranted = DeviceHelper.isShizukuGranted();
    int shizukuUid = shizukuGranted ? DeviceHelper.getShizukuUid() : -1;
    boolean porterGranted = PorterClient.isGranted();
    int porterUid = porterGranted ? DeviceHelper.getPorterUid() : -1;
    sb.append("Privs: su=").append(rootGranted)
        .append(", shizuku=").append(shizukuGranted ? ("uid=" + shizukuUid) : "no")
        .append(", porter=").append(porterGranted ? ("uid=" + porterUid) : "no")
        .append("\n");

    sb.append("LastScan: root=").append(lastScanRoot)
        .append(" (rootReq=").append(lastScanRootRequired).append(")")
        .append(", backend=").append(lastScanBackend);
    if (lastScanDurationMs >= 0) {
      sb.append(", time=").append(lastScanDurationMs).append("ms");
    }
    sb.append("\n");

    if (!lastScanStats.isEmpty()) {
      sb.append("Stats: ").append(lastScanStats).append("\n");
    }
    if (!lastScanStderr.isEmpty()) {
      sb.append("Scanner: ").append(lastScanStderr.replace("\n", " | ")).append("\n");
    }
    if (!lastScanError.isEmpty()) {
      sb.append("Error: ").append(lastScanError.replace("\n", " | ")).append("\n");
    }
    return sb.toString().trim();
  }

  public static void copyToClipboard(@NonNull Context context) {
    String report = buildReport(context);
    ClipboardManager cb = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
    if (cb != null) {
      cb.setPrimaryClip(ClipData.newPlainText("DiskUsage Diagnostics", report));
      Toast.makeText(context, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show();
    }
  }
}
