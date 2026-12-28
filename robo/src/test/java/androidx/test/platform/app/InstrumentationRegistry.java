package androidx.test.platform.app;
import android.app.*; import android.content.*; import android.os.*; import android.view.*; import java.util.*;
public class InstrumentationRegistry { static Instrumentation i; public static Instrumentation getInstrumentation() { return i; } public static void registerInstance(Instrumentation x, Bundle b) { i = x; } }
