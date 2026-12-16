package com.vendguard.sdk.privileged;

import android.annotation.SuppressLint;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Privileged capture and input injection entry point launched via app_process under su/shell.
 * Connects outbound to the host app's UNIX abstract socket and streams H.264/JPEG + input.
 */
@SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})
public final class VendGuardPrivilegedServer {
    private static final AtomicBoolean RUNNING = new AtomicBoolean(true);
    private static final int DISPLAY_FLAGS_MIRROR = 1 << 4; // VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
    private static final int INJECT_MODE_ASYNC = 0;

    private final String socketName;
    private final String token;
    private final int maxEdge;
    private final int targetFps;
    private final String codec;

    private Object inputManager;
    private Method injectInputMethod;
    private Method setDisplayIdMotionMethod;
    private Method setDisplayIdKeyMethod;
    private KeyCharacterMap virtualKeyboard;

    private volatile int displayWidth = 720;
    private volatile int displayHeight = 1280;
    private volatile int layerStack = 0;
    private volatile long touchDownTime = 0L;

    private VendGuardPrivilegedServer(String socketName, String token, int maxEdge, int targetFps, String codec) {
        this.socketName = socketName;
        this.token = token;
        this.maxEdge = maxEdge;
        this.targetFps = targetFps;
        this.codec = codec;
    }

    public static void main(String[] args) {
        if (args.length < 4) {
            System.err.println("Usage: VendGuardPrivilegedServer <socket> <maxEdge> <fps> <codec>");
            System.exit(2);
            return;
        }
        try {
            exemptHiddenApis();
            BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
            String token = stdin.readLine();
            if (token == null || token.isEmpty()) {
                System.err.println("Missing auth token on stdin");
                System.exit(3);
                return;
            }
            String socket = args[0];
            int maxEdge = Integer.parseInt(args[1]);
            int fps = Integer.parseInt(args[2]);
            String codec = args[3];
            new VendGuardPrivilegedServer(socket, token.trim(), maxEdge, fps, codec).run();
        } catch (Throwable t) {
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void exemptHiddenApis() {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method getDeclaredMethod = Class.class.getDeclaredMethod("getDeclaredMethod", String.class, Class[].class);
            Class<?> vmRuntimeClass = (Class<?>) forName.invoke(null, "dalvik.system.VMRuntime");
            Method getRuntime = (Method) getDeclaredMethod.invoke(vmRuntimeClass, "getRuntime", new Class[0]);
            Method setExemptions = (Method) getDeclaredMethod.invoke(vmRuntimeClass, "setHiddenApiExemptions", new Class[]{String[].class});
            Object runtime = getRuntime.invoke(null);
            setExemptions.invoke(runtime, (Object) new String[]{"L"});
        } catch (Throwable ignored) {
            // Root/shell processes are generally already exempt on most builds.
        }
    }

    private void run() throws Exception {
        initInputManager();
        refreshDisplayInfo();
        wakeUpIfNeeded();

        LocalSocket videoSocket = connectChannel("VIDEO");
        LocalSocket inputSocket = connectChannel("INPUT");

        Thread inputThread = new Thread(() -> runInputLoop(inputSocket), "vg-priv-input");
        inputThread.setDaemon(true);
        inputThread.start();

        try {
            streamDisplay(videoSocket);
        } finally {
            RUNNING.set(false);
            closeQuietly(videoSocket);
            closeQuietly(inputSocket);
        }
    }

    private LocalSocket connectChannel(String role) throws Exception {
        LocalSocket socket = new LocalSocket();
        socket.connect(new LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT));
        OutputStream out = socket.getOutputStream();
        out.write((role + ":" + token + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        return socket;
    }

    private void initInputManager() {
        try {
            Class<?> imClass;
            try {
                imClass = Class.forName("android.hardware.input.InputManagerGlobal");
            } catch (ClassNotFoundException ignored) {
                imClass = Class.forName("android.hardware.input.InputManager");
            }
            Method getInstance = imClass.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            inputManager = getInstance.invoke(null);
            injectInputMethod = imClass.getMethod("injectInputEvent", InputEvent.class, int.class);
            injectInputMethod.setAccessible(true);
            virtualKeyboard = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
            try {
                setDisplayIdMotionMethod = MotionEvent.class.getMethod("setDisplayId", int.class);
                setDisplayIdKeyMethod = KeyEvent.class.getMethod("setDisplayId", int.class);
            } catch (NoSuchMethodException ignored) {
            }
        } catch (Throwable t) {
            System.err.println("InputManager init failed: " + t);
        }
    }

    private void refreshDisplayInfo() {
        try {
            Class<?> dmgClass = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Method getInstance = dmgClass.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object dmg = getInstance.invoke(null);
            Method getDisplayInfo = dmgClass.getMethod("getDisplayInfo", int.class);
            Object info = getDisplayInfo.invoke(dmg, Display.DEFAULT_DISPLAY);
            if (info != null) {
                Class<?> infoClass = info.getClass();
                int w = readIntField(infoClass, info, "logicalWidth", displayWidth);
                int h = readIntField(infoClass, info, "logicalHeight", displayHeight);
                int ls = readIntField(infoClass, info, "layerStack", 0);
                if (w > 0 && h > 0) {
                    displayWidth = w;
                    displayHeight = h;
                }
                layerStack = ls;
            }
        } catch (Throwable t) {
            System.err.println("DisplayInfo failed: " + t);
        }
    }

    private static int readIntField(Class<?> cls, Object obj, String name, int fallback) {
        try {
            Field f = cls.getField(name);
            return f.getInt(obj);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private void wakeUpIfNeeded() {
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = smClass.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, "power");
            if (binder != null) {
                Class<?> stub = Class.forName("android.os.IPowerManager$Stub");
                Object pm = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
                Method isInteractive = pm.getClass().getMethod("isInteractive");
                boolean awake = Boolean.TRUE.equals(isInteractive.invoke(pm));
                if (!awake) {
                    injectKeyCode(KeyEvent.KEYCODE_WAKEUP);
                    SystemClock.sleep(250);
                }
            }
        } catch (Throwable ignored) {
            injectKeyCode(KeyEvent.KEYCODE_WAKEUP);
        }
    }

    private void streamDisplay(LocalSocket videoSocket) throws Exception {
        DataOutputStream out = new DataOutputStream(videoSocket.getOutputStream());
        while (RUNNING.get()) {
            refreshDisplayInfo();
            int srcW = displayWidth;
            int srcH = displayHeight;
            double scale = Math.min(1.0, (double) maxEdge / (double) Math.max(srcW, srcH));
            int outW = even((int) Math.round(srcW * scale));
            int outH = even((int) Math.round(srcH * scale));

            if ("h264".equals(codec)) {
                streamH264Session(out, srcW, srcH, outW, outH);
            } else {
                streamJpegSession(out, srcW, srcH, outW, outH);
            }
            if (RUNNING.get()) {
                SystemClock.sleep(200);
            }
        }
    }

    private void streamH264Session(DataOutputStream out, int srcW, int srcH, int outW, int outH) throws Exception {
        MediaCodec encoder = createEncoder(outW, outH);
        Surface surface = encoder.createInputSurface();
        VirtualDisplayHandle display = null;
        try {
            encoder.start();
            display = createVirtualDisplay(srcW, srcH, outW, outH, surface);
            byte[] parameterSets = new byte[0];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long lastKeepalive = SystemClock.elapsedRealtime();
            long lastDisplayCheck = lastKeepalive;

            while (RUNNING.get()) {
                long now = SystemClock.elapsedRealtime();
                if (now - lastDisplayCheck >= 1_000) {
                    lastDisplayCheck = now;
                    int prevW = displayWidth;
                    int prevH = displayHeight;
                    refreshDisplayInfo();
                    if (displayWidth != prevW || displayHeight != prevH) {
                        // Orientation changed; recreate encoder & virtual display cleanly.
                        break;
                    }
                }
                int index = encoder.dequeueOutputBuffer(info, 25_000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat fmt = encoder.getOutputFormat();
                    parameterSets = extractParameterSets(fmt);
                    continue;
                }
                if (index < 0) {
                    if (now - lastKeepalive >= 5_000) {
                        writePacket(out, 0, new byte[0], 0, 0);
                        lastKeepalive = now;
                    }
                    continue;
                }
                try {
                    if (info.size <= 0) continue;
                    ByteBuffer buf = encoder.getOutputBuffer(index);
                    if (buf == null) continue;
                    buf.position(info.offset);
                    buf.limit(info.offset + info.size);
                    byte[] bytes = new byte[info.size];
                    buf.get(bytes);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        parameterSets = ensureAnnexB(bytes);
                        continue;
                    }
                    boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                    if (key && parameterSets.length > 0) {
                        byte[] combined = new byte[parameterSets.length + bytes.length];
                        System.arraycopy(parameterSets, 0, combined, 0, parameterSets.length);
                        System.arraycopy(bytes, 0, combined, parameterSets.length, bytes.length);
                        writePacket(out, 1, combined, 0, combined.length);
                    } else {
                        writePacket(out, key ? 1 : 0, bytes, 0, bytes.length);
                    }
                    lastKeepalive = SystemClock.elapsedRealtime();
                } finally {
                    encoder.releaseOutputBuffer(index, false);
                }
            }
        } finally {
            if (display != null) display.release();
            try { encoder.stop(); } catch (Throwable ignored) {}
            encoder.release();
            surface.release();
        }
    }

    private void streamJpegSession(DataOutputStream out, int srcW, int srcH, int outW, int outH) throws Exception {
        ImageReader reader = ImageReader.newInstance(outW, outH, PixelFormat.RGBA_8888, 2);
        VirtualDisplayHandle display = null;
        Bitmap bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        ByteBuffer pixels = ByteBuffer.allocate(outW * outH * 4);
        long interval = maxEdge <= 750 ? 75L : (maxEdge >= 1920 ? 110L : 90L);
        byte[] lastFrame = null;
        long lastSentAt = 0L;
        long lastDisplayCheck = SystemClock.elapsedRealtime();

        try {
            display = createVirtualDisplay(srcW, srcH, outW, outH, reader.getSurface());
            while (RUNNING.get()) {
                long cycleStart = SystemClock.elapsedRealtime();
                if (cycleStart - lastDisplayCheck >= 1_000) {
                    lastDisplayCheck = cycleStart;
                    int prevW = displayWidth;
                    int prevH = displayHeight;
                    refreshDisplayInfo();
                    if (displayWidth != prevW || displayHeight != prevH) break;
                }
                byte[] next = null;
                Image image = reader.acquireLatestImage();
                if (image != null) {
                    try {
                        next = encodeJpeg(image, bitmap, pixels);
                    } finally {
                        image.close();
                    }
                }
                boolean changed = next != null && (lastFrame == null || !java.util.Arrays.equals(next, lastFrame));
                if (changed) lastFrame = next;
                long now = SystemClock.elapsedRealtime();
                if ((changed || now - lastSentAt >= 2_000) && lastFrame != null) {
                    writePacket(out, 2, lastFrame, 0, lastFrame.length);
                    lastSentAt = SystemClock.elapsedRealtime();
                }
                long sleep = Math.max(10L, interval - (SystemClock.elapsedRealtime() - cycleStart));
                SystemClock.sleep(sleep);
            }
        } finally {
            if (display != null) display.release();
            reader.close();
            bitmap.recycle();
        }
    }

    private byte[] encodeJpeg(Image image, Bitmap bitmap, ByteBuffer pixels) {
        Image.Plane plane = image.getPlanes()[0];
        if (plane.getPixelStride() != 4) return null;
        ByteBuffer src = plane.getBuffer();
        int rowBytes = bitmap.getWidth() * 4;
        int rowStride = plane.getRowStride();
        int limit = src.limit();
        pixels.clear();
        for (int row = 0; row < bitmap.getHeight(); row++) {
            int offset = row * rowStride;
            src.limit(limit);
            src.position(offset);
            src.limit(offset + rowBytes);
            pixels.put(src);
        }
        pixels.flip();
        bitmap.copyPixelsFromBuffer(pixels);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        int[] qualities = maxEdge <= 750 ? new int[]{70, 55, 40} : (maxEdge >= 1920 ? new int[]{60, 45, 30} : new int[]{65, 50, 35});
        for (int q : qualities) {
            jpeg.reset();
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, q, jpeg) && jpeg.size() <= 2 * 1024 * 1024) {
                return jpeg.toByteArray();
            }
        }
        return null;
    }

    private MediaCodec createEncoder(int width, int height) throws Exception {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, targetFps);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        int baseBitrate = maxEdge <= 750 ? 1_200_000 : (maxEdge >= 1920 ? 4_000_000 : 2_500_000);
        format.setInteger(MediaFormat.KEY_BIT_RATE, targetFps >= 60 ? baseBitrate * 2 : baseBitrate);
        if (Build.VERSION.SDK_INT >= 29) {
            format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, (float) targetFps);
        }
        MediaCodec encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            return encoder;
        } catch (Exception e) {
            encoder.release();
            throw e;
        }
    }

    private byte[] extractParameterSets(MediaFormat fmt) {
        ByteArrayOutputStream acc = new ByteArrayOutputStream();
        for (String name : new String[]{"csd-0", "csd-1"}) {
            ByteBuffer bb = fmt.getByteBuffer(name);
            if (bb != null) {
                byte[] b = new byte[bb.remaining()];
                bb.get(b);
                byte[] annexB = ensureAnnexB(b);
                acc.write(annexB, 0, annexB.length);
            }
        }
        return acc.toByteArray();
    }

    private static byte[] ensureAnnexB(byte[] bytes) {
        if (bytes.length >= 4 && bytes[0] == 0 && bytes[1] == 0 &&
                (bytes[2] == 1 || (bytes[2] == 0 && bytes[3] == 1))) {
            return bytes;
        }
        byte[] out = new byte[bytes.length + 4];
        out[3] = 1;
        System.arraycopy(bytes, 0, out, 4, bytes.length);
        return out;
    }

    private static synchronized void writePacket(DataOutputStream out, int flag, byte[] data, int off, int len) throws Exception {
        out.writeInt(len);
        out.writeByte(flag);
        if (len > 0) {
            out.write(data, off, len);
        }
        out.flush();
    }

    private static int even(int v) {
        return (Math.max(2, v) / 2) * 2;
    }

    private interface VirtualDisplayHandle {
        void release();
    }

    private VirtualDisplayHandle createVirtualDisplay(int srcW, int srcH, int outW, int outH, Surface surface) throws Exception {
        if (Build.VERSION.SDK_INT < 34) {
            try {
                return createSurfaceControlDisplay(srcW, srcH, outW, outH, surface);
            } catch (Throwable scError) {
                System.err.println("SurfaceControl failed, trying DisplayManager: " + scError);
            }
        }
        try {
            return createDisplayManagerVirtualDisplay(outW, outH, surface);
        } catch (Throwable dmError) {
            return createSurfaceControlDisplay(srcW, srcH, outW, outH, surface);
        }
    }

    private VirtualDisplayHandle createSurfaceControlDisplay(int srcW, int srcH, int outW, int outH, Surface surface) throws Exception {
        Class<?> scClass = Class.forName("android.view.SurfaceControl");
        Method createDisplay = scClass.getMethod("createDisplay", String.class, boolean.class);
        final IBinder display = (IBinder) createDisplay.invoke(null, "VendGuardPriv", false);
        Rect srcRect = new Rect(0, 0, srcW, srcH);
        Rect dstRect = new Rect(0, 0, outW, outH);

        try {
            Method openTx = scClass.getMethod("openTransaction");
            Method closeTx = scClass.getMethod("closeTransaction");
            Method setSurface = scClass.getMethod("setDisplaySurface", IBinder.class, Surface.class);
            Method setProjection = scClass.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class);
            Method setLayerStack = scClass.getMethod("setDisplayLayerStack", IBinder.class, int.class);
            openTx.invoke(null);
            try {
                setSurface.invoke(null, display, surface);
                setProjection.invoke(null, display, 0, srcRect, dstRect);
                setLayerStack.invoke(null, display, layerStack);
            } finally {
                closeTx.invoke(null);
            }
        } catch (NoSuchMethodException legacyMissing) {
            Class<?> txClass = Class.forName("android.view.SurfaceControl$Transaction");
            Object tx = txClass.getConstructor().newInstance();
            txClass.getMethod("setDisplaySurface", IBinder.class, Surface.class).invoke(tx, display, surface);
            txClass.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class).invoke(tx, display, 0, srcRect, dstRect);
            txClass.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(tx, display, layerStack);
            txClass.getMethod("apply").invoke(tx);
        }

        Method destroyDisplay = scClass.getMethod("destroyDisplay", IBinder.class);
        return () -> {
            try {
                destroyDisplay.invoke(null, display);
            } catch (Throwable ignored) {
            }
        };
    }

    private VirtualDisplayHandle createDisplayManagerVirtualDisplay(int outW, int outH, Surface surface) throws Exception {
        Method createMethod = DisplayManager.class.getMethod(
                "createVirtualDisplay", String.class, int.class, int.class, int.class, Surface.class
        );
        final Object vd = createMethod.invoke(null, "VendGuardPriv", outW, outH, Display.DEFAULT_DISPLAY, surface);
        if (vd == null) throw new IllegalStateException("DisplayManager.createVirtualDisplay returned null");
        final Method release = vd.getClass().getMethod("release");
        return () -> {
            try {
                release.invoke(vd);
            } catch (Throwable ignored) {
            }
        };
    }

    private void runInputLoop(LocalSocket inputSocket) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputSocket.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (RUNNING.get() && (line = reader.readLine()) != null) {
                if (line.isEmpty()) continue;
                try {
                    JSONObject obj = new JSONObject(line);
                    String kind = obj.optString("kind", "");
                    if ("stop".equals(kind)) {
                        RUNNING.set(false);
                        break;
                    } else if ("wake".equals(kind)) {
                        wakeUpIfNeeded();
                    } else {
                        handleInput(obj);
                    }
                } catch (Throwable t) {
                    System.err.println("Input command failed: " + t);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void handleInput(JSONObject obj) {
        String kind = obj.optString("kind", "");
        switch (kind) {
            case "touch": {
                String action = obj.optString("action", "");
                float x = (float) (obj.optDouble("x", 0.0) * displayWidth);
                float y = (float) (obj.optDouble("y", 0.0) * displayHeight);
                long now = SystemClock.uptimeMillis();
                int mot;
                if ("down".equals(action)) {
                    touchDownTime = now;
                    mot = MotionEvent.ACTION_DOWN;
                } else if ("move".equals(action)) {
                    if (touchDownTime == 0L) touchDownTime = now;
                    mot = MotionEvent.ACTION_MOVE;
                } else if ("up".equals(action)) {
                    if (touchDownTime == 0L) touchDownTime = now;
                    mot = MotionEvent.ACTION_UP;
                } else if ("cancel".equals(action)) {
                    if (touchDownTime == 0L) touchDownTime = now;
                    mot = MotionEvent.ACTION_CANCEL;
                } else {
                    return;
                }
                injectMotion(touchDownTime, now, mot, x, y);
                if (mot == MotionEvent.ACTION_UP || mot == MotionEvent.ACTION_CANCEL) {
                    touchDownTime = 0L;
                }
                break;
            }
            case "tap": {
                float x = (float) (obj.optDouble("x", 0.0) * displayWidth);
                float y = (float) (obj.optDouble("y", 0.0) * displayHeight);
                long down = SystemClock.uptimeMillis();
                injectMotion(down, down, MotionEvent.ACTION_DOWN, x, y);
                SystemClock.sleep(30);
                injectMotion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
                break;
            }
            case "swipe": {
                float startX = (float) (obj.optDouble("x", 0.0) * displayWidth);
                float startY = (float) (obj.optDouble("y", 0.0) * displayHeight);
                float endX = (float) (obj.optDouble("endX", 0.0) * displayWidth);
                float endY = (float) (obj.optDouble("endY", 0.0) * displayHeight);
                int duration = Math.max(80, Math.min(1500, obj.optInt("durationMs", 250)));
                JSONArray pts = obj.optJSONArray("points");

                long down = SystemClock.uptimeMillis();
                injectMotion(down, down, MotionEvent.ACTION_DOWN, startX, startY);
                if (pts != null && pts.length() > 0) {
                    long stepMs = Math.max(10L, duration / (pts.length() + 1L));
                    for (int i = 0; i < pts.length() && i < 32; i++) {
                        JSONObject p = pts.optJSONObject(i);
                        if (p == null) continue;
                        SystemClock.sleep(stepMs);
                        injectMotion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                                (float) (p.optDouble("x", 0.0) * displayWidth),
                                (float) (p.optDouble("y", 0.0) * displayHeight));
                    }
                    SystemClock.sleep(stepMs);
                } else {
                    int steps = Math.max(4, Math.min(20, duration / 20));
                    long stepMs = Math.max(10L, duration / steps);
                    for (int i = 1; i < steps; i++) {
                        float t = (float) i / steps;
                        SystemClock.sleep(stepMs);
                        injectMotion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                                startX + (endX - startX) * t, startY + (endY - startY) * t);
                    }
                    SystemClock.sleep(stepMs);
                }
                injectMotion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, endX, endY);
                break;
            }
            case "key": {
                String key = obj.optString("key", "");
                switch (key) {
                    case "HOME": injectKeyCode(KeyEvent.KEYCODE_HOME); break;
                    case "BACK": injectKeyCode(KeyEvent.KEYCODE_BACK); break;
                    case "APP_SWITCH": injectKeyCode(KeyEvent.KEYCODE_APP_SWITCH); break;
                    case "VOLUME_UP": injectKeyCode(KeyEvent.KEYCODE_VOLUME_UP); break;
                    case "VOLUME_DOWN": injectKeyCode(KeyEvent.KEYCODE_VOLUME_DOWN); break;
                    case "LOCK": injectKeyCode(KeyEvent.KEYCODE_POWER); break;
                }
                break;
            }
            case "keycode": {
                int code = mapKeyCode(obj.optString("keyCode", ""));
                if (code != KeyEvent.KEYCODE_UNKNOWN) {
                    injectKeyCode(code);
                }
                break;
            }
            case "text": {
                injectText(obj.optString("text", ""));
                break;
            }
        }
    }

    private void injectMotion(long downTime, long eventTime, int action, float x, float y) {
        if (inputManager == null || injectInputMethod == null) return;
        MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        if (setDisplayIdMotionMethod != null) {
            try { setDisplayIdMotionMethod.invoke(event, Display.DEFAULT_DISPLAY); } catch (Throwable ignored) {}
        }
        try {
            injectInputMethod.invoke(inputManager, event, INJECT_MODE_ASYNC);
        } catch (Throwable ignored) {
        } finally {
            event.recycle();
        }
    }

    private void injectKeyCode(int keyCode) {
        if (inputManager == null || injectInputMethod == null) return;
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
        KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
        if (setDisplayIdKeyMethod != null) {
            try {
                setDisplayIdKeyMethod.invoke(down, Display.DEFAULT_DISPLAY);
                setDisplayIdKeyMethod.invoke(up, Display.DEFAULT_DISPLAY);
            } catch (Throwable ignored) {}
        }
        try {
            injectInputMethod.invoke(inputManager, down, INJECT_MODE_ASYNC);
            injectInputMethod.invoke(inputManager, up, INJECT_MODE_ASYNC);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void injectText(String text) {
        if (text.isEmpty() || inputManager == null || injectInputMethod == null) return;
        if (virtualKeyboard != null) {
            KeyEvent[] events = virtualKeyboard.getEvents(text.toCharArray());
            if (events != null) {
                for (KeyEvent event : events) {
                    if (setDisplayIdKeyMethod != null) {
                        try { setDisplayIdKeyMethod.invoke(event, Display.DEFAULT_DISPLAY); } catch (Throwable ignored) {}
                    }
                    try { injectInputMethod.invoke(inputManager, event, INJECT_MODE_ASYNC); } catch (Throwable ignored) {}
                }
                return;
            }
        }
        long now = SystemClock.uptimeMillis();
        KeyEvent multi = new KeyEvent(now, text, KeyCharacterMap.VIRTUAL_KEYBOARD, 0);
        if (setDisplayIdKeyMethod != null) {
            try { setDisplayIdKeyMethod.invoke(multi, Display.DEFAULT_DISPLAY); } catch (Throwable ignored) {}
        }
        try {
            injectInputMethod.invoke(inputManager, multi, INJECT_MODE_ASYNC);
        } catch (Throwable ignored) {
        }
    }

    private static int mapKeyCode(String name) {
        switch (name) {
            case "KEYCODE_ENTER": return KeyEvent.KEYCODE_ENTER;
            case "KEYCODE_DEL": return KeyEvent.KEYCODE_DEL;
            case "KEYCODE_FORWARD_DEL": return KeyEvent.KEYCODE_FORWARD_DEL;
            case "KEYCODE_TAB": return KeyEvent.KEYCODE_TAB;
            case "KEYCODE_ESCAPE": return KeyEvent.KEYCODE_ESCAPE;
            case "KEYCODE_SPACE": return KeyEvent.KEYCODE_SPACE;
            case "KEYCODE_DPAD_UP": return KeyEvent.KEYCODE_DPAD_UP;
            case "KEYCODE_DPAD_DOWN": return KeyEvent.KEYCODE_DPAD_DOWN;
            case "KEYCODE_DPAD_LEFT": return KeyEvent.KEYCODE_DPAD_LEFT;
            case "KEYCODE_DPAD_RIGHT": return KeyEvent.KEYCODE_DPAD_RIGHT;
            case "KEYCODE_MOVE_HOME": return KeyEvent.KEYCODE_MOVE_HOME;
            case "KEYCODE_MOVE_END": return KeyEvent.KEYCODE_MOVE_END;
            case "KEYCODE_PAGE_UP": return KeyEvent.KEYCODE_PAGE_UP;
            case "KEYCODE_PAGE_DOWN": return KeyEvent.KEYCODE_PAGE_DOWN;
            case "KEYCODE_BACK": return KeyEvent.KEYCODE_BACK;
            case "KEYCODE_HOME": return KeyEvent.KEYCODE_HOME;
            case "KEYCODE_APP_SWITCH": return KeyEvent.KEYCODE_APP_SWITCH;
            case "KEYCODE_WAKEUP": return KeyEvent.KEYCODE_WAKEUP;
            default: return KeyEvent.KEYCODE_UNKNOWN;
        }
    }

    private static void closeQuietly(LocalSocket socket) {
        if (socket != null) {
            try { socket.close(); } catch (Throwable ignored) {}
        }
    }
}
