# Uso pessoal: sem ofuscar (facilita ler erros), só remove o que não é usado
-dontobfuscate

# NewPipeExtractor (inclui padrões de "há X dias" carregados por reflexão)
-keep class org.schabi.newpipe.extractor.** { *; }

# Rhino (executa o JavaScript do player do YouTube)
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**

# Protobuf (usado pelo extractor nas requisições ao YouTube)
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}

-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn com.google.re2j.**
-dontwarn org.jspecify.annotations.**
-dontwarn javax.annotation.**
