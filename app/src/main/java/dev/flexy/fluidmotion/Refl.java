package dev.flexy.fluidmotion;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class Refl {
    private static final Map<String, Field> FIELDS = new ConcurrentHashMap<>();
    private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();
    private static final Set<String> MISSING = ConcurrentHashMap.newKeySet();

    private Refl() {
    }

    public static Class<?> findClass(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable th) {
            if (MISSING.add("class:" + name)) {
                XLog.i("class not found: " + name);
            }
            return null;
        }
    }

    public static Field field(Class<?> cls, String name) {
        String key = cls.getName() + "#" + name;
        Field f = FIELDS.get(key);
        if (f != null) {
            return f;
        }
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Field f2 = c.getDeclaredField(name);
                f2.setAccessible(true);
                FIELDS.put(key, f2);
                return f2;
            } catch (Throwable ignored) {
            }
        }
        if (MISSING.add("field:" + key)) {
            XLog.i("field not found: " + key);
        }
        return null;
    }

    public static Object get(Object obj, String name) {
        Field f;
        if (obj != null && (f = field(obj.getClass(), name)) != null) {
            try {
                return f.get(obj);
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    public static boolean set(Object obj, String name, Object value) {
        Field f;
        if (obj == null || (f = field(obj.getClass(), name)) == null) {
            return false;
        }
        try {
            f.set(obj, value);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int getInt(Object obj, String name, int def) {
        Object v = get(obj, name);
        return v instanceof Integer ? (Integer) v : def;
    }

    public static float getFloat(Object obj, String name, float def) {
        Object v = get(obj, name);
        return v instanceof Float ? (Float) v : def;
    }

    public static boolean getBool(Object obj, String name, boolean def) {
        Object v = get(obj, name);
        return v instanceof Boolean ? (Boolean) v : def;
    }

    public static Method method(Class<?> cls, String name, int paramCount) {
        String key = cls.getName() + "#" + name + "/" + paramCount;
        Method m = METHODS.get(key);
        if (m != null) {
            return m;
        }
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            for (Method cand : c.getDeclaredMethods()) {
                if (cand.getName().equals(name) && cand.getParameterTypes().length == paramCount) {
                    cand.setAccessible(true);
                    METHODS.put(key, cand);
                    return cand;
                }
            }
        }
        if (MISSING.add("method:" + key)) {
            XLog.i("method not found: " + key);
        }
        return null;
    }

    public static Method methodAny(Class<?> cls, int paramCount, String... names) {
        for (String name : names) {
            String key = cls.getName() + "#" + name + "/" + paramCount;
            Method cached = METHODS.get(key);
            if (cached != null) {
                return cached;
            }
            for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
                for (Method cand : c.getDeclaredMethods()) {
                    if (cand.getName().equals(name) && cand.getParameterTypes().length == paramCount) {
                        cand.setAccessible(true);
                        METHODS.put(key, cand);
                        return cand;
                    }
                }
            }
        }
        String joined = String.join("|", names);
        String missKey = cls.getName() + "#" + joined + "/" + paramCount;
        if (MISSING.add("method:" + missKey)) {
            XLog.i("method not found: " + missKey);
        }
        return null;
    }

    public static Object call(Object obj, String name, Object... args) {
        Method m;
        if (obj == null || (m = method(obj.getClass(), name, args.length)) == null) {
            return null;
        }
        try {
            return m.invoke(obj, args);
        } catch (Throwable t) {
            XLog.e("call failed: " + name, t);
            return null;
        }
    }

    public static int hookAll(Class<?> cls, String name, XC_MethodHook hook) {
        if (cls == null) {
            return 0;
        }
        int n = 0;
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && !Modifier.isAbstract(m.getModifiers())) {
                XposedBridge.hookMethod(m, hook);
                n++;
            }
        }
        if (n == 0) {
            XLog.i("nothing to hook: " + cls.getName() + "#" + name);
        }
        return n;
    }

    public static int hookAll(ClassLoader cl, String className, String name, XC_MethodHook hook) {
        Class<?> cls = findClass(className, cl);
        if (cls == null) {
            return 0;
        }
        return hookAll(cls, name, hook);
    }

    public static int hookConstructors(ClassLoader cl, String className, XC_MethodHook hook) {
        Class<?> cls = findClass(className, cl);
        if (cls == null) {
            return 0;
        }
        Set<?> set = XposedBridge.hookAllConstructors(cls, hook);
        int n = set != null ? set.size() : 0;
        if (n == 0) {
            XLog.i("no constructors hooked: " + className);
        }
        return n;
    }
}
