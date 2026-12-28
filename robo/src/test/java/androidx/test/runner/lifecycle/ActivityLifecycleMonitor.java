package androidx.test.runner.lifecycle;
import android.app.*; import android.content.*; import android.os.*; import android.view.*; import java.util.*;
public interface ActivityLifecycleMonitor { void addLifecycleCallback(ActivityLifecycleCallback c); void removeLifecycleCallback(ActivityLifecycleCallback c); Stage getLifecycleStageOf(Activity a); Collection<Activity> getActivitiesInStage(Stage s); }
