package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Build;

import org.lsposed.hiddenapibypass.HiddenApiBypass;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * A user font for the whole app. It replaces the platform default typeface (paints and views
 * without an explicit one) and Telegram's own medium/bold typefaces.
 */
public class AppFont {

    private static final String PREFS = "chagram_font";
    private static final String KEY = "current";
    private static final long MAX_SIZE = 30 * 1024 * 1024;

    private static Typeface regular;
    private static Typeface bold;
    private static Typeface italic;
    private static Typeface boldItalic;

    private static Typeface originalDefault;
    private static Typeface originalDefaultBold;
    private static Typeface originalSansSerif;
    private static final Map<String, Typeface> originalSystemMap = new HashMap<>();

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static File dir() {
        File dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "chagram_fonts");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    public static boolean isActive() {
        return regular != null;
    }

    /** Name of the applied font file, null for the default font. */
    public static String currentName() {
        return prefs().getString(KEY, null);
    }

    public static ArrayList<String> installed() {
        ArrayList<String> names = new ArrayList<>();
        String[] list = dir().list();
        if (list != null) {
            Arrays.sort(list, String.CASE_INSENSITIVE_ORDER);
            for (String name : list) {
                if (isFontName(name)) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    public static boolean isFontName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase();
        return lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc");
    }

    /** Called once from Application.onCreate, before any view exists. */
    public static void init() {
        String name = currentName();
        if (name != null && !load(new File(dir(), name))) {
            prefs().edit().remove(KEY).apply();
        }
    }

    /** Bold typeface for AndroidUtilities, null when the default font is in use. */
    public static Typeface bold() {
        return bold;
    }

    /** Replacement for one of Telegram's bundled typefaces, null to keep the bundled one. */
    public static Typeface forAsset(String assetPath) {
        if (regular == null || assetPath == null) {
            return null;
        }
        switch (assetPath) {
            case AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM:
            case AndroidUtilities.TYPEFACE_ROBOTO_EXTRA_BOLD:
                return bold;
            case AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM_ITALIC:
                return boldItalic;
            case "fonts/ritalic.ttf":
                return italic;
            default:
                return null;
        }
    }

    /** Copies a font into the app and applies it at once. Returns false if it is not a usable font. */
    public static boolean install(InputStream stream, String name) {
        if (!isFontName(name)) {
            return false;
        }
        name = new File(name).getName();
        File temp = new File(dir(), "import.tmp");
        try (InputStream in = stream; OutputStream out = new FileOutputStream(temp)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_SIZE) {
                    throw new IOException("font is too large");
                }
                out.write(buffer, 0, read);
            }
        } catch (Exception e) {
            FileLog.e(e);
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return false;
        }
        File target = new File(dir(), name);
        if (!hasFontHeader(temp) || !temp.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return false;
        }
        return apply(name);
    }

    /** Applies an installed font, or the default one for null, and redraws the whole interface. */
    public static boolean apply(String name) {
        Typeface oldBold = AndroidUtilities.bold();
        if (name == null) {
            regular = bold = italic = boldItalic = null;
            restore();
            prefs().edit().remove(KEY).apply();
        } else {
            if (!load(new File(dir(), name))) {
                return false;
            }
            prefs().edit().putString(KEY, name).apply();
        }
        AndroidUtilities.mediumTypeface = null;
        refreshThemePaints(oldBold, AndroidUtilities.bold());
        Theme.reloadAllResources(ApplicationLoader.applicationContext);
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        return true;
    }

    private static boolean hasFontHeader(File file) {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            int magic = f.readInt();
            return magic == 0x00010000 || magic == 0x4F54544F /* OTTO */ || magic == 0x74727565 /* true */ || magic == 0x74746366 /* ttcf */;
        } catch (Exception e) {
            return false;
        }
    }

    /** Whether the font's table directory lists 'fvar'. */
    private static boolean isVariable(File file) {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            if (f.readInt() == 0x74746366 /* ttcf */) {
                return false;
            }
            int tables = f.readUnsignedShort();
            for (int i = 0; i < tables; i++) {
                f.seek(12 + 16L * i);
                if (f.readInt() == 0x66766172 /* fvar */) {
                    return true;
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return false;
    }

    private static boolean load(File file) {
        if (!file.isFile() || !hasFontHeader(file)) {
            return false;
        }
        try {
            Typeface base = Typeface.createFromFile(file);
            if (base == null) {
                return false;
            }
            Typeface heavy;
            if (Build.VERSION.SDK_INT >= 26 && isVariable(file)) {
                // a variable font has a real bold on its weight axis
                heavy = new Typeface.Builder(file).setFontVariationSettings("'wght' 700").setWeight(700).build();
            } else {
                // a single static face: let the system synthesize the bold
                heavy = Typeface.create(base, Typeface.BOLD);
            }
            regular = base;
            bold = heavy;
            italic = Typeface.create(base, Typeface.ITALIC);
            boldItalic = Typeface.create(heavy, Typeface.BOLD_ITALIC);
            override();
            return true;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private static void override() {
        if (originalDefault == null) {
            originalDefault = Typeface.DEFAULT;
            originalDefaultBold = Typeface.DEFAULT_BOLD;
            originalSansSerif = Typeface.SANS_SERIF;
        }
        setStatic("DEFAULT", regular);
        setStatic("DEFAULT_BOLD", bold);
        setStatic("SANS_SERIF", regular);
        setNativeDefault(regular);
        try {
            Field field = Typeface.class.getDeclaredField("sSystemFontMap");
            field.setAccessible(true);
            Map<String, Typeface> map = (Map<String, Typeface>) field.get(null);
            for (String family : new String[]{"sans-serif", "sans-serif-medium", "sans-serif-light"}) {
                if (map.containsKey(family)) {
                    if (!originalSystemMap.containsKey(family)) {
                        originalSystemMap.put(family, map.get(family));
                    }
                    map.put(family, family.endsWith("medium") ? bold : regular);
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static void restore() {
        if (originalDefault == null) {
            return;
        }
        setStatic("DEFAULT", originalDefault);
        setStatic("DEFAULT_BOLD", originalDefaultBold);
        setStatic("SANS_SERIF", originalSansSerif);
        setNativeDefault(originalDefault);
        try {
            Field field = Typeface.class.getDeclaredField("sSystemFontMap");
            field.setAccessible(true);
            ((Map<String, Typeface>) field.get(null)).putAll(originalSystemMap);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static void setStatic(String name, Typeface value) {
        try {
            Field field = Typeface.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** The typeface native code uses for paints without one. */
    private static void setNativeDefault(Typeface typeface) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                HiddenApiBypass.invoke(Typeface.class, null, "setDefault", typeface);
                return;
            }
            Field instance = Typeface.class.getDeclaredField("native_instance");
            instance.setAccessible(true);
            long pointer = instance.getLong(typeface);
            if (Build.VERSION.SDK_INT >= 28) {
                HiddenApiBypass.invoke(Typeface.class, null, "nativeSetDefault", pointer);
            } else {
                Method method = Typeface.class.getDeclaredMethod("nativeSetDefault", long.class);
                method.setAccessible(true);
                method.invoke(null, pointer);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /** Theme's cached paints hold the old bold typeface and are not all recreated by a reload. */
    private static void refreshThemePaints(Typeface from, Typeface to) {
        if (from == null || to == null) {
            return;
        }
        for (Field field : Theme.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(null);
                if (value instanceof Paint) {
                    swap((Paint) value, from, to);
                } else if (value instanceof Paint[]) {
                    for (Paint paint : (Paint[]) value) {
                        swap(paint, from, to);
                    }
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
    }

    private static void swap(Paint paint, Typeface from, Typeface to) {
        if (paint != null && paint.getTypeface() == from) {
            paint.setTypeface(to);
        }
    }
}
