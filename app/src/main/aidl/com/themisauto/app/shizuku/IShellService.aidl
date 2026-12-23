package com.themisauto.app.shizuku;

interface IShellService {
    void destroy() = 16777114;
    boolean tap(int x, int y) = 1;
    boolean swipe(int x1, int y1, int x2, int y2, int durationMs) = 2;
    boolean pressBack() = 3;
    String getForegroundPackage() = 4;
}
