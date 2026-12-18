# Shizuku UserService is instantiated by name in a Shizuku-spawned
# process; R8 must never shrink or rename it or the AIDL stub.
-keep class com.geka.scgkeg.ShellUserService { *; }
-keep class com.geka.scgkeg.IShellService { *; }
-keep class com.geka.scgkeg.IShellService$Stub { *; }
-keep class com.geka.scgkeg.IShellService$Stub$Proxy { *; }
