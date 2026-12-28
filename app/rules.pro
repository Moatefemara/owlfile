-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses
-dontobfuscate
# These look their parts up by name.
-keep class com.jcraft.jsch.** { *; }
-keep class jcifs.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.apache.commons.net.ftp.parser.** { *; }
-keep class org.slf4j.nop.** { *; }
-dontwarn **
