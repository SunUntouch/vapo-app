# R8 rules of the Android app (inbox/vapo-app#22).
#
# Nothing is needed for kotlinx.serialization, Compose, AndroidX or ZXing: their libraries ship
# consumer rules. The app uses no reflection and looks up no resources by name.
# Add a rule here only with a comment that says what it fixes.

# Readable stack traces from user reports: keep file names and line numbers (the class names are
# still obfuscated; map them back with build/outputs/mapping/release/mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Reproducible builds (F-Droid): R8 9.5 decides by thread timing whether a parameter of emitAbort and of its access$
# bridge gets a narrower type, so two builds of the same commit can differ. Found in smart-sunrise, same case and fix:
# https://github.com/stcksmsh/overgrown/pull/63. This app does not use the Flow operators that need the class
# (take, transformWhile) yet; the rule keeps the first use from breaking the F-Droid build (inbox/vapo-app#66).
-keepclassmembers,allowobfuscation,allowshrinking class kotlinx.coroutines.flow.FlowKt__LimitKt {
    *** *emitAbort*(...);
}
