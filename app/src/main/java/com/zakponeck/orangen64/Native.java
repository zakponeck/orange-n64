package com.zakponeck.orangen64;
import android.view.Surface;
public class Native {
    static { System.loadLibrary("orange"); }
    public static native boolean start(Surface surface, String corePath, String romPath,
                                       String systemDir, String saveDir, int resW, int resH, int profile, int frameskip);
    public static native void stop();
    // La Surface puede destruirse y recrearse (inicio/recientes) sin reiniciar el juego.
    public static native void attachSurface(Surface surface);
    public static native void detachSurface();
    public static native void setPaused(boolean paused);
    public static native int status(); // 0 cargando, 1 jugando, -1 fallo
    public static native int sampleRate();
    public static native int drainAudio(short[] out);
    public static native void setButton(int id, boolean pressed);
    public static native void setAnalog(int x, int y);
    public static native void clearInput();
    public static native void reset();
    public static native byte[] serialize();
    public static native boolean unserialize(byte[] data);
    // Trucos GameShark validados en Java: una linea por truco, pares "AAAAAAAA VVVV".
    public static native boolean applyCheats(String codes);
    // [ancho, alto, pixeles ARGB...] del ultimo fotograma o null.
    public static native int[] capturePixels();
    // IDs libretro; con alt-map del nucleo: A=B, B=Y, C-Arr=X, C-Ab=A, C-Izq=L, C-Der=R,
    // Z=L2, R=R2, L=SELECT, Start=START
    public static final int B=0,Y=1,SELECT=2,START=3,UP=4,DOWN=5,LEFT=6,RIGHT=7,A=8,X=9,L=10,R=11,L2=12,R2=13;
}
