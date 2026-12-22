#!/usr/bin/env bash
set -Eeuo pipefail
[[ $GITHUB_ACTIONS == true && $RUNNER_ENVIRONMENT == github-hosted ]]
(cd pairs && sha256sum -c SHA256SUMS)
export lane=$1
IFS=- read -r suite api shape <<< "$lane"
export suite api shape
export target=default profile='Nexus One' avd=offline
case "$shape" in
  round|square) target=android-wear; profile=wearos_square; if [[ $shape == round ]]; then profile=wearos_small_round; fi ;;
  '') if ((api >= 28)); then profile='Nexus 5'; fi ;;
  *) exit 2 ;;
esac
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
export ANDROID_AVD_HOME="$RUNNER_TEMP/qa-avd"
mkdir -p "$ANDROID_AVD_HOME" results
sudo chmod 666 /dev/kvm
command -v ffmpeg || (sudo apt-get -qq update && sudo apt-get -qq -y install ffmpeg)
python3 -c 'from PIL import Image' || python3 -m pip install --quiet pillow
image="system-images;android-$api;$target;x86"
sdkmanager --install emulator "$image"
[[ $suite != recommend ]] || avd=recommend-cards
extras=()
[[ $suite != picker && $suite != backup ]] || extras=(-c 256M)
avdmanager create avd -n "$avd" -k "$image" -d "$profile" "${extras[@]}" <<<no
if [[ $suite == recommend ]]; then bash scripts/ui/recommend-cards.sh prepare; fi
if [[ $lane == compat-19 || $lane == settings-19 || $suite == myspace* || $suite == pull || $suite == short ]]; then
  cfg="$ANDROID_AVD_HOME/$avd.avd/config.ini"
  sed -Ei '/^(hw\.lcd\.(width|height|density)|skin\.(name|path))[[:space:]]*=/d' "$cfg"
  printf '%s\n' 'hw.lcd.width=240' 'hw.lcd.height=240' 'hw.lcd.density=160' 'skin.name=240x240' 'skin.path=_no_skin' >> "$cfg"
fi
# Only loopback is present in this fresh Linux network namespace. Drop back to
# the hosted runner identity before launching adb, emulator or fixture commands.
export outer=$(readlink /proc/self/ns/net)
sudo unshare --net bash -ec '
  ip link set lo up
  exec setpriv --reuid="$1" --regid="$2" --init-groups --no-new-privs env -i "${@:3}" bash scripts/compat-qa/guest.sh
' _ "$(id -u)" "$(id -g)" "HOME=$HOME" "PATH=$PATH" "USER=$USER" "LANG=C.UTF-8" \
  "outer=$outer" "lane=$lane" "suite=$suite" "api=$api" "target=$target" "profile=$profile" "avd=$avd" "shape=$shape" \
  "ANDROID_HOME=$ANDROID_HOME" "ANDROID_SDK_ROOT=$ANDROID_HOME" "ANDROID_AVD_HOME=$ANDROID_AVD_HOME" \
  "GITHUB_ACTIONS=true" "RUNNER_ENVIRONMENT=github-hosted" "RUNNER_TEMP=$RUNNER_TEMP" "GITHUB_RUN_ID=$GITHUB_RUN_ID" \
  "GITHUB_SHA=$GITHUB_SHA" "GITHUB_REPOSITORY=$GITHUB_REPOSITORY" "GITHUB_SERVER_URL=$GITHUB_SERVER_URL" "BASE=$BASE"
