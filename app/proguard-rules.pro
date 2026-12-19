# SQLCipher calls into its Java classes from native code.
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }

# kotpass (KeePass) parses XML and maps KDBX headers to enums by name.
-keep class app.keemobile.kotpass.** { *; }
