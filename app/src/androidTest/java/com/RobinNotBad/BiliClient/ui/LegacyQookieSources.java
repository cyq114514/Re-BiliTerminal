package com.RobinNotBad.BiliClient.ui;

import java.io.File;
import java.io.IOException;

/** Only for the API 19 synthetic guest. The OS data root may itself be an alias. */
final class LegacyQookieSources {
    private LegacyQookieSources() {}

    static File directory(File data, File files, String name, boolean fresh) throws IOException {
        if (!name.equals("qookie-geometry") && !name.equals("qookie-transfer-fixture"))
            throw new IOException("unexpected fixture");
        File root = data.getCanonicalFile();
        File expected = new File(root, "files");
        if (!root.isDirectory() || !expected.equals(files.getCanonicalFile()) ||
                !expected.equals(expected.getCanonicalFile()) || !expected.isDirectory())
            throw new IOException("unsafe fixture parent");
        File dir = new File(expected, name);
        // mkdir also fails for a dangling link or an existing empty directory.
        if ((fresh && !dir.mkdir()) || !dir.equals(dir.getCanonicalFile()) || !dir.isDirectory())
            throw new IOException("unsafe fixture directory");
        return dir;
    }

    static File renderTarget(File bound, File files, String name, boolean fresh) throws IOException {
        if (bound == null || !bound.getParentFile().equals(files.getCanonicalFile())
                || !"qookie-geometry".equals(bound.getName()))
            throw new IOException("unexpected render directory");
        return regular(bound, name, fresh);
    }

    static File regular(File dir, String name, boolean fresh) throws IOException {
        if (!name.matches("[a-z0-9-]+[.]png[.]b64|bytes-[0-9]+[.]bin") ||
                !dir.equals(dir.getCanonicalFile()) || !dir.isDirectory())
            throw new IOException("unexpected fixture path");
        File file = new File(dir, name);
        if ((fresh && !file.createNewFile()) || !file.equals(file.getCanonicalFile()) || !file.isFile())
            throw new IOException("unsafe fixture source");
        return file;
    }
}
