#!/system/bin/sh
# Pushed only to the already-fenced clean hosted API19/21 emulator.
# Shell v1, old toolbox/mksh: no printf, no pipe-dependent guest exit, no chmod,
# no mount command, no substitute storage path, no real user file enumeration.
api=$1
nonce=$2
case "$api" in 19|21) ;; *) echo "SD_FAILURE identity"; exit 1;; esac
case "$nonce" in ''|*[!a-zA-Z0-9]*) echo "SD_FAILURE identity"; exit 1;; esac
echo "SD_GUEST_BEGIN api=$api"
k=0; b=0
[ "$(getprop ro.kernel.qemu)" = 1 ] && k=1
[ "$(getprop ro.boot.qemu)" = 1 ] && b=1
echo "SD_QEMU kernel=$k boot=$b"
[ "$(getprop ro.build.version.sdk)" = "$api" ] && { [ "$k" = 1 ] || [ "$b" = 1 ]; } ||
    { echo "SD_FAILURE identity"; exit 1; }
case "$(id)" in uid=0\(*|uid=0) uid=root;; uid=2000\(*|uid=2000) uid=shell;; *) uid=other;; esac
echo "SD_UID $uid"
[ "$uid" != other ] || { echo "SD_FAILURE identity"; exit 1; }

# The actual EXTERNAL_STORAGE chosen by this guest, not a fallback or alternate.
root=${EXTERNAL_STORAGE:-}
case "$root" in
    /storage/sdcard0) root_kind=sdcard0;;
    /storage/sdcard|/mnt/sdcard|/sdcard) root_kind=sdcard-alias;;
    /storage/emulated/legacy|/storage/emulated/0) root_kind=emulated;;
    /mnt/shell/emulated/0) root_kind=shell-emulated;;
    /storage/self/primary) root_kind=primary-alias;;
    '') root_kind=missing;; *) root_kind=unexpected;;
esac
echo "SD_EXTERNAL $root_kind"
mmc=0; vold=0
for block in /sys/class/block/mmcblk* /sys/block/mmcblk* /dev/block/mmcblk*; do
    [ ! -e "$block" ] || mmc=1
done
for block in /dev/block/vold/*; do
    [ ! -e "$block" ] || vold=1
done
echo "SD_BLOCK mmc=$mmc vold=$vold"
exact=0; primary=0; secondary=0; fuse=0; rw=0
if [ -r /proc/mounts ]; then
    while IFS=' ' read -r device mountpoint filesystem options rest; do
        [ "$mountpoint" != "$root" ] || exact=1
        case "$mountpoint" in
            /storage/sdcard0|/storage/sdcard|/mnt/media_rw/sdcard0|/mnt/sdcard|/sdcard|/storage/emulated|/storage/emulated/legacy|/storage/emulated/0|/mnt/shell/emulated|/mnt/shell/emulated/0|/storage/self/primary)
                primary=1
                case "$filesystem" in fuse|sdcardfs) fuse=1;; esac
                case ",$options," in *,rw,*) rw=1;; esac
                ;;
            /storage/sdcard1|/mnt/media_rw/sdcard1) secondary=1;;
        esac
    done </proc/mounts
fi
echo "SD_MOUNTS exact=$exact primary=$primary secondary=$secondary fuse=$fuse rw=$rw"
exists=0; dir=0; writable=0
case "$root_kind" in missing|unexpected) ;; *)
    [ ! -e "$root" ] || exists=1
    [ ! -d "$root" ] || dir=1
    [ ! -w "$root" ] || writable=1
esac
echo "SD_ROOT exists=$exists dir=$dir writable=$writable"
case "$root_kind" in missing|unexpected) echo "SD_FAILURE root-path"; exit 1;; esac
[ "$dir" = 1 ] && [ "$writable" = 1 ] || { echo "SD_FAILURE root-dir"; exit 1; }
{ [ "$exact" = 1 ] || [ "$primary" = 1 ]; } && [ "$rw" = 1 ] ||
    { echo "SD_FAILURE mount-unproven"; exit 1; }

probe="$root/.re-bili-ci-sd-$nonce"
[ ! -e "$probe" ] || { echo "SD_FAILURE existing-probe"; exit 1; }
# Noclobber and a unique disposable nonce. On write failure ownership of a
# partial marker is not assumed; report residue and fail, never overwrite.
if ! (set -C; echo RE_BILI_SD_FIXTURE > "$probe") 2>/dev/null; then
    [ ! -e "$probe" ] || echo "SD_RESIDUE uncertain"
    echo "SD_FAILURE write"
    exit 1
fi
echo "SD_WRITE ok"
read_ok=0
if value=$(cat "$probe" 2>/dev/null) && [ "$value" = RE_BILI_SD_FIXTURE ]; then
    read_ok=1; echo "SD_READ ok"
else
    echo "SD_FAILURE read"
fi
if rm "$probe" 2>/dev/null && [ ! -e "$probe" ]; then
    echo "SD_DELETE ok"
else
    echo "SD_FAILURE cleanup"; exit 1
fi
[ "$read_ok" = 1 ] || exit 1
echo SD_GUEST_READY
exit 0
