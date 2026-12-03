package com.droiddeck.launcher.files;

import android.content.Context;
import java.io.File;
import java.io.IOException;

public final class HorizonStorage {
    private HorizonStorage() {}

    public static File workspace(Context context) {
        File workspace = new File(context.getFilesDir(), "workspace");
        workspace.mkdirs();
        return workspace;
    }

    public static boolean owns(Context context, File file) {
        if (file == null || !file.isAbsolute()) return false;
        try {
            File canonical = file.getCanonicalFile();
            if (under(canonical, context.getFilesDir()) || under(canonical, context.getCacheDir())) return true;
            for (File dir : context.getExternalFilesDirs(null)) {
                if (dir != null && under(canonical, dir)) return true;
            }
            return false;
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private static boolean under(File path, File root) throws IOException {
        return path.toPath().startsWith(root.getCanonicalFile().toPath());
    }
}
