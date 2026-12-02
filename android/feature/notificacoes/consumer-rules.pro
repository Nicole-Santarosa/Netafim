# Classes de rede serializadas com kotlinx.serialization.
-keepclassmembers class com.example.netafim.notificacoes.dados.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.netafim.notificacoes.dados.**$$serializer { *; }
