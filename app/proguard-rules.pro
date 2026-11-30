# libstillwater_stems.so calls NativeCheckpointConverter.Listener.onTensor(II)Z by name.
-keep interface app.stillwater.isolation.NativeCheckpointConverter$Listener { *; }
-keep class * implements app.stillwater.isolation.NativeCheckpointConverter$Listener { *; }
# libstillwater_llama.so calls LlamaEvents.emit([B)V by name on the callback it's given.
-keep interface app.stillwater.ai.provider.LlamaEvents { *; }
-keep class * implements app.stillwater.ai.provider.LlamaEvents { *; }
