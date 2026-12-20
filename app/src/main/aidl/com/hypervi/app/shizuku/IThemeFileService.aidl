package com.hypervi.app.shizuku;

interface IThemeFileService {
    void destroy() = 16777114;

    boolean exists(String path) = 1;
    boolean isDirectory(String path) = 2;
    String[] listFiles(String dirPath) = 3;
    byte[] readFile(String path) = 4;
    boolean writeFileAtomic(String destPath, in byte[] data) = 5;
    boolean copyFile(String srcPath, String destPath) = 6;
    boolean mkdirs(String dirPath) = 7;
    long fileSize(String path) = 8;
    String execShell(String command) = 9;
}
