-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep Android entry points (activities, receivers, services, application)
-keep public class com.mihomo.tproxy.TunClashApplication
-keep public class com.mihomo.tproxy.MainActivity
-keep public class com.mihomo.tproxy.AutomationActivity
-keep public class com.mihomo.tproxy.AutomationReceiver
-keep public class com.mihomo.tproxy.QuickTileService
-keep public class com.mihomo.tproxy.HandoffNotifyReceiver
-keep public class com.mihomo.tproxy.SubAutoUpdateJobService
-keep public class com.mihomo.tproxy.TunClashWidgetProvider

# Keep ViewModels instantiated reflectively by ViewModelProvider
-keep class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# Keep Kotlin coroutines internal reflective checks happy
-dontwarn kotlinx.coroutines.**
