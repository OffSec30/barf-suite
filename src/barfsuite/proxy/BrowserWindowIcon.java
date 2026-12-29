package barfsuite.proxy;

import barfsuite.core.Debug;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 *
 * <p>A desktop panel shows the icon a window advertises in its
 * {@code _NET_WM_ICON} property, and the browser advertises its vendor's. So,
 * while the browser runs, every top-level window carrying the class Barf Suite
 * launched it with has that property rewritten to the orange globe as it
 * appears. Only windows of that class are touched, so the user's own browser
 * is left alone. The property is written through the X library by a small
 * helper run with the system Python, because the icon array is far larger
 * than the command-line property tools accept. Needs an X display; where
 * there is none, the desktop entry mapping remains the fallback.
 */
final class BrowserWindowIcon {
    private BrowserWindowIcon() {}

    private static final int[] SIZES = {16, 24, 32, 48, 64, 128};

    /** Windows: the property-store id the taskbar groups the browser's windows under, so the skull shows there too. */
    private static final String AUMID = "BarfSuite.Browser";

    /** The helper: find the class's top-level windows and brand the ones not yet done. */
    private static final String HELPER = """
            import ctypes, struct, sys
            icon_file, wm_class = sys.argv[1], sys.argv[2].encode()
            X = ctypes.CDLL("libX11.so.6")
            vp, ul, ci = ctypes.c_void_p, ctypes.c_ulong, ctypes.c_int
            X.XOpenDisplay.restype = vp; X.XOpenDisplay.argtypes = [ctypes.c_char_p]
            X.XDefaultRootWindow.restype = ul; X.XDefaultRootWindow.argtypes = [vp]
            X.XInternAtom.restype = ul; X.XInternAtom.argtypes = [vp, ctypes.c_char_p, ci]
            X.XQueryTree.argtypes = [vp, ul, ctypes.POINTER(ul), ctypes.POINTER(ul), ctypes.POINTER(ctypes.POINTER(ul)), ctypes.POINTER(ctypes.c_uint)]
            X.XGetWindowProperty.argtypes = [vp, ul, ul, ctypes.c_long, ctypes.c_long, ci, ul, ctypes.POINTER(ul), ctypes.POINTER(ci), ctypes.POINTER(ul), ctypes.POINTER(ul), ctypes.POINTER(ctypes.c_void_p)]
            X.XChangeProperty.argtypes = [vp, ul, ul, ul, ci, ci, vp, ci]
            X.XFree.argtypes = [vp]; X.XFlush.argtypes = [vp]; X.XCloseDisplay.argtypes = [vp]
            d = X.XOpenDisplay(None)
            if not d: sys.exit(0)
            A = lambda n: X.XInternAtom(d, n, 0)
            WM_CLASS, STRING, ICON, CARDINAL, MARK = A(b"WM_CLASS"), A(b"STRING"), A(b"_NET_WM_ICON"), A(b"CARDINAL"), A(b"_BARFSUITE_ICON")
            def prop(w, atom, typ):
                t, f, n, b, p = ul(), ci(), ul(), ul(), ctypes.c_void_p()
                if X.XGetWindowProperty(d, w, atom, 0, 4096, 0, typ, ctypes.byref(t), ctypes.byref(f), ctypes.byref(n), ctypes.byref(b), ctypes.byref(p)) != 0 or not p.value:
                    return None
                out = ctypes.string_at(p.value, n.value * (8 if f.value == 32 else f.value // 8))
                X.XFree(p); return out
            def children(w):
                r, par, kids, n = ul(), ul(), ctypes.POINTER(ul)(), ctypes.c_uint()
                if not X.XQueryTree(d, w, ctypes.byref(r), ctypes.byref(par), ctypes.byref(kids), ctypes.byref(n)): return []
                out = [kids[i] for i in range(n.value)]
                if n.value: X.XFree(kids)
                return out
            raw = open(icon_file, "rb").read()
            vals = struct.unpack("<%dI" % (len(raw) // 4), raw)
            arr = (ul * len(vals))(*vals)
            one = (ul * 1)(1)
            done = 0
            root = X.XDefaultRootWindow(d)
            level = children(root)
            for depth in range(3):
                nxt = []
                for w in level:
                    c = prop(w, WM_CLASS, STRING)
                    if c and wm_class in c.split(b"\\0"):
                        if prop(w, MARK, CARDINAL) is None:
                            X.XChangeProperty(d, w, ICON, CARDINAL, 32, 0, arr, len(vals))
                            X.XChangeProperty(d, w, MARK, CARDINAL, 32, 0, one, 1)
                            done += 1
                    else:
                        nxt.extend(children(w))
                level = nxt
            X.XFlush(d); X.XCloseDisplay(d)
            print(done)
            """;

    /** Watch the browser process and brand each of its windows as they open. */
    static void watch(Process browser) {
        if (browser == null) return;
        // Windows has no window-class property and no X library: the skull is
        // sent to the browser's windows directly, through a small PowerShell
        // helper (WM_SETICON plus the taskbar's property store).
        if (barfsuite.core.Os.WINDOWS) { watchWindows(browser); return; }
        if (System.getenv("DISPLAY") == null) return;
        final Path dir = Path.of(System.getProperty("user.home"), ".barfsuite", "browser");
        final Path helper = dir.resolve("brand-window.py");
        final Path icon = dir.resolve("window-icon.argb");
        try {
            Files.createDirectories(dir);
            Files.writeString(helper, HELPER, StandardCharsets.UTF_8);
            if (!Files.exists(icon)) Files.write(icon, iconData());
        } catch (Exception e) {
            return;
        }
        final Path log = dir.resolve("window-icon.log");
        Thread t = new Thread(() -> {
            int idle = 0;
            try { Files.writeString(log, "session=" + System.getenv("XDG_SESSION_TYPE")
                    + " desktop=" + System.getenv("XDG_CURRENT_DESKTOP") + " display=" + System.getenv("DISPLAY") + "\n"); }
            catch (Exception ignore) { }
            while (browser.isAlive()) {
                try {
                    Process p = new ProcessBuilder("python3", "-I", helper.toString(), icon.toString(), BrowserDesktopEntry.WM_CLASS)
                            .redirectErrorStream(true).start();
                    String out = new String(p.getInputStream().readAllBytes()).trim();
                    int rc = p.waitFor();
                    // A short record of what the helper did, for support.
                    if (rc != 0 || !out.equals("0")) {
                        try { Files.writeString(log, "rc=" + rc + " " + out + "\n", StandardCharsets.UTF_8,
                                java.nio.file.StandardOpenOption.APPEND); } catch (Exception ignore) { }
                    }
                    if (rc != 0 && ++idle > 3) return;   // no Python or no X library: give up quietly
                    Thread.sleep(out.equals("0") ? 1500 : 500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    // One failed probe (a busy machine, a missing tool) stops
                    // the icon mirror for this session; leave a trace of why.
                    Debug.error("browser window icon watcher failed; icon mirroring stopped", e);
                    return;
                }
            }
        }, "browser-icon");
        t.setDaemon(true);
        t.start();
    }

    /** The property value as little-endian 32-bit words: per size, width, height, then ARGB pixels. */
    private static byte[] iconData() {
        int words = 0;
        for (int s : SIZES) words += 2 + s * s;
        ByteBuffer b = ByteBuffer.allocate(words * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int s : SIZES) {
            BufferedImage img = BrowserDesktopEntry.icon(s);
            b.putInt(s).putInt(s);
            for (int y = 0; y < s; y++)
                for (int x = 0; x < s; x++) b.putInt(img.getRGB(x, y));
        }
        return b.array();
    }

    // ---------------- Windows: WM_SETICON + the taskbar's property store ----------------

    /**
     * The helper: while the browser process lives, find its visible top-level
     * windows (title bar present), send each one the suite's skull as its
     * small and large icon, and set the window's AppUserModelID to the
     * suite's, so the taskbar groups the testing browser on its own and falls
     * back to the window icon - the vendor's icon stops showing there. Runs
     * for the browser's lifetime and ends when the process does.
     */
    private static final String HELPER_PS = """
            param([int]$OwnerPid, [string]$IconPath, [string]$LogFile, [string]$Aumid)
            $ErrorActionPreference = 'Continue'
            Add-Type @'
            using System;
            using System.Runtime.InteropServices;
            public class BarfBrand {
                public delegate bool EnumProc(IntPtr h, IntPtr lp);
                [DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr lp);
                [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
                [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
                [DllImport("user32.dll")] public static extern int GetWindowLong(IntPtr h, int idx);
                [DllImport("user32.dll")] public static extern IntPtr SendMessage(IntPtr h, int msg, IntPtr wp, IntPtr lp);
                [DllImport("user32.dll")] public static extern IntPtr LoadImage(IntPtr h, string name, uint type, int cx, int cy, uint load);
                [DllImport("user32.dll")] public static extern int GetSystemMetrics(int i);
                [DllImport("shell32.dll")] public static extern int SHGetPropertyStoreForWindow(IntPtr hwnd, ref Guid iid, out IntPtr store);
                [DllImport("ole32.dll")] public static extern int CoInitializeEx(IntPtr r, uint mode);
                public const uint IMAGE_ICON = 1;
                public const uint LR_LOADFROMFILE = 0x10;
                public static readonly Guid IID_IPS = new Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF4B");
                [ComImport, Guid("886D8EEB-8CF2-4446-8D02-CDBA1DBDCF4B"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
                public interface IPropertyStore {
                    void GetCount(out uint count);
                    void GetAt(uint i, out PropertyKey key);
                    void GetValue(ref PropertyKey key, out PropVariant value);
                    void SetValue(ref PropertyKey key, ref PropVariant value);
                    void Commit();
                }
                [StructLayout(LayoutKind.Sequential)]
                public struct PropertyKey { public Guid fmtid; public uint pid; }
                [StructLayout(LayoutKind.Sequential)]
                public struct PropVariant { public short vt; public short r1; public short r2; public short r3; public IntPtr p; public long pad; }
                public static void Brand(IntPtr hwnd, string iconPath, string aumid) {
                    IntPtr small = LoadImage(IntPtr.Zero, iconPath, IMAGE_ICON,
                            GetSystemMetrics(49), GetSystemMetrics(50), LR_LOADFROMFILE);
                    IntPtr big = LoadImage(IntPtr.Zero, iconPath, IMAGE_ICON,
                            GetSystemMetrics(11), GetSystemMetrics(13), LR_LOADFROMFILE);
                    SendMessage(hwnd, 0x80, (IntPtr)0, small);
                    SendMessage(hwnd, 0x80, (IntPtr)1, big);
                    IntPtr unk;
                    if (SHGetPropertyStoreForWindow(hwnd, ref IID_IPS, out unk) == 0 && unk != IntPtr.Zero) {
                        IPropertyStore store = (IPropertyStore)Marshal.GetObjectForIUnknown(unk);
                        PropertyKey key = new PropertyKey();
                        key.fmtid = new Guid("9F4C2855-9F79-4B39-A8D0-EF059ED5C77C");
                        key.pid = 5;
                        PropVariant pv = new PropVariant();
                        pv.vt = 31;
                        pv.p = Marshal.StringToHGlobalUni(aumid);
                        store.SetValue(ref key, ref pv);
                        store.Commit();
                    }
                }
            }
            '@
            [BarfBrand]::CoInitializeEx([IntPtr]::Zero, 2) | Out-Null
            $done = @{}
            "$(Get-Date -Format o) watching pid=$OwnerPid icon=$IconPath" | Out-File -FilePath $LogFile -Append -Encoding utf8
            while ($true) {
                if (-not (Get-Process -Id $OwnerPid -ErrorAction SilentlyContinue)) { break }
                $cb = [BarfBrand+EnumProc]{ param($h, $lp)
                    try {
                        $wpid = [uint32]0
                        [BarfBrand]::GetWindowThreadProcessId($h, [ref]$wpid) | Out-Null
                        if ($wpid -eq [uint32]$OwnerPid -and [BarfBrand]::IsWindowVisible($h) -and -not $done.ContainsKey("$h")) {
                            $style = [BarfBrand]::GetWindowLong($h, -16)
                            if (($style -band 0x00C00000) -eq 0x00C00000) {
                                [BarfBrand]::Brand($h, $IconPath, $Aumid)
                                $done["$h"] = $true
                                "$(Get-Date -Format o) hwnd=$h branded" | Out-File -FilePath $LogFile -Append -Encoding utf8
                            }
                        }
                    } catch { }
                    return $true
                }
                [BarfBrand]::EnumWindows($cb, [IntPtr]::Zero) | Out-Null
                Start-Sleep -Milliseconds 700
            }
            "$(Get-Date -Format o) browser gone; watcher exits" | Out-File -FilePath $LogFile -Append -Encoding utf8
            """;

    /** Windows: write the skull .ico and the helper, then hand the browser's pid to one watcher process. */
    private static void watchWindows(Process browser) {
        final Path dir = Path.of(System.getProperty("user.home"), ".barfsuite", "browser");
        final Path icon = dir.resolve("window-icon.ico");
        final Path helper = dir.resolve("brand-window.ps1");
        final Path log = dir.resolve("window-icon-win.log");
        try {
            Files.createDirectories(dir);
            Files.write(icon, icoBytes());
            Files.writeString(helper, HELPER_PS, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Debug.error("browser window icon: could not write the helper", e);
            return;
        }
        try {
            new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
                    "-WindowStyle", "Hidden", "-File", helper.toString(),
                    "-OwnerPid", String.valueOf(browser.pid()),
                    "-IconPath", icon.toString(),
                    "-LogFile", log.toString(),
                    "-Aumid", AUMID)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()))
                    .start();
        } catch (Exception e) {
            Debug.error("browser window icon: the helper did not start", e);
        }
    }

    /** The icon as a Windows .ico file: one PNG-compressed entry per size (Vista and later read these). */
    private static byte[] icoBytes() {
        List<byte[]> pngs = new ArrayList<>();
        for (int s : SIZES) {
            try {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(skullImage(s), "png", b);
                pngs.add(b.toByteArray());
            } catch (Exception e) {
                return new byte[0];
            }
        }
        int total = 6 + 16 * pngs.size();
        for (byte[] p : pngs) total += p.length;
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) 0).putShort((short) 1).putShort((short) pngs.size());
        int offset = 6 + 16 * pngs.size();
        for (int i = 0; i < pngs.size(); i++) {
            int s = SIZES[i];
            b.put((byte) (s >= 256 ? 0 : s));      // width  (0 encodes 256)
            b.put((byte) (s >= 256 ? 0 : s));      // height
            b.put((byte) 0);                        // palette entries
            b.put((byte) 0);                        // reserved
            b.putShort((short) 1);                  // planes
            b.putShort((short) 32);                 // bits per pixel
            b.putInt(pngs.get(i).length);
            b.putInt(offset);
            offset += pngs.get(i).length;
        }
        for (byte[] p : pngs) b.put(p);
        return b.array();
    }

    /** The suite's mark: the skull the agent tools draw, in the dark theme's terminal green. */
    private static java.awt.image.BufferedImage skullImage(int size) {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(
                size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(java.awt.RenderingHints.KEY_STROKE_CONTROL, java.awt.RenderingHints.VALUE_STROKE_PURE);
        float u = size / 24f;   // the mark is laid out on a 24 grid, as the agent icons draw it
        g.setColor(new java.awt.Color(0x3F, 0xE0, 0x7F));
        g.setStroke(new java.awt.BasicStroke(Math.max(1.6f, 1.6f * u),
                java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND));
        java.awt.geom.Path2D p = new java.awt.geom.Path2D.Double();
        p.moveTo(12 * u, 3 * u);
        p.append(new java.awt.geom.Arc2D.Double(4 * u, 3 * u, 16 * u, 16 * u, 90, 90,
                java.awt.geom.Arc2D.OPEN), true);
        p.quadTo(4 * u, 16.5 * u, 7 * u, 17.1 * u);
        p.lineTo(7 * u, 20 * u);
        p.quadTo(7 * u, 21 * u, 8 * u, 21 * u);
        p.lineTo(16 * u, 21 * u);
        p.quadTo(17 * u, 21 * u, 17 * u, 20 * u);
        p.lineTo(17 * u, 17.1 * u);
        p.quadTo(20 * u, 16.5 * u, 20 * u, 11 * u);
        p.append(new java.awt.geom.Arc2D.Double(4 * u, 3 * u, 16 * u, 16 * u, 0, 90,
                java.awt.geom.Arc2D.OPEN), true);
        p.closePath();
        g.draw(p);
        g.fill(new java.awt.geom.Ellipse2D.Double(7.6 * u, 10.6 * u, 2.8 * u, 2.8 * u));
        g.fill(new java.awt.geom.Ellipse2D.Double(13.6 * u, 10.6 * u, 2.8 * u, 2.8 * u));
        g.draw(new java.awt.geom.Line2D.Double(10 * u, 21 * u, 10 * u, 19 * u));
        g.draw(new java.awt.geom.Line2D.Double(14 * u, 21 * u, 14 * u, 19 * u));
        g.dispose();
        return img;
    }
}
