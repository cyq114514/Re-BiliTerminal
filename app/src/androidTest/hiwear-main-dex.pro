# AndroidTest-only: standalone SAF fixture provider starts in its own UID and
# process on API19, before the test runner's multidex loader can run there.
-keep class com.RobinNotBad.BiliClient.hiwear.HiwearFixtureDocuments { *; }
-keep class com.RobinNotBad.BiliClient.hiwear.HiwearFixtureDocuments$* { *; }
