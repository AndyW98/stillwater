# libstillwater_stems.so calls NativeCheckpointConverter.Listener.onTensor(II)Z by name.
-keep interface app.stillwater.isolation.NativeCheckpointConverter$Listener { *; }
-keep class * implements app.stillwater.isolation.NativeCheckpointConverter$Listener { *; }
