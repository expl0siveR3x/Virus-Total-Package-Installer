# User service classes are loaded reflectively inside the Shizuku shell process.
-keep class com.vtinstaller.app.UserService { *; }
-keep interface com.vtinstaller.app.IUserService { *; }
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
