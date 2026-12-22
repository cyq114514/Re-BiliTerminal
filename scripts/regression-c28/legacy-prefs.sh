# Inserted directly after old APK installation in the disposable settings runner.
# Preserve all current v2 fixtures and all original migration/UI assertions.
test "$(git -C settings-baseline rev-parse HEAD)" = 96639cf3d23511f7e0d00e52bd915c3e72e4b0ad
cat > "$RUNNER_TEMP/legacy-disabled.xml" <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="crash_report_opt_in_asked" value="true" />
    <boolean name="crash_report_opt_in" value="false" />
    <boolean name="usage_stats_opt_in" value="false" />
    <boolean name="crash_report_asked" value="true" />
    <boolean name="crash_report_enable" value="false" />
    <boolean name="usage_stats_enable" value="false" />
</map>
XML
device push "$RUNNER_TEMP/legacy-disabled.xml" /data/local/tmp/legacy-disabled.xml
device shell "run-as $app sh -c 'mkdir -p shared_prefs && test ! -e shared_prefs/default.xml && cp /data/local/tmp/legacy-disabled.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml && echo SEEDED_LEGACY_OFF'" | grep SEEDED_LEGACY_OFF
