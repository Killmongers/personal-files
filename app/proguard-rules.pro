# Keep ViewBinding and core models clean under R8
-keepclassmembers class * extends androidx.fragment.app.Fragment {
    public <init>();
}
