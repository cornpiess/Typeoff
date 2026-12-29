#!/usr/bin/env bash
# 在模拟器上跑引擎测试，再用发布包走一遍引导、下载和键盘，并截图。
set -euo pipefail
out=screenshots
mkdir -p $out
pkg=io.github.cornpiess.typeoff
ime=$pkg/.ime.VoiceImeService

adb logcat -G 16M
adb logcat -c
if ! gradle connectedDebugAndroidTest -PemulatorAbi --stacktrace; then
  adb logcat -d | grep -E 'EngineTest|PolishEngine|AiService|AndroidRuntime|DEBUG' | tail -120
  exit 1
fi
adb logcat -d -s EngineTest PolishEngine | tee $out/engine.txt
adb uninstall $pkg || true

# 找到包含指定文字的控件中心点
locate() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
  adb exec-out cat /sdcard/ui.xml 2>/dev/null | tr '>' '\n' | grep -F "$1" | head -1 |
    sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p' |
    awk '{ print int(($1+$3)/2), int(($2+$4)/2) }'
}
# 找不到就向上滚动页面
find_on_page() {
  for _ in 1 2 3 4 5 6; do
    point=$(locate "$1")
    if [ -n "$point" ]; then echo "$point"; return 0; fi
    adb shell input swipe 500 1500 500 800 300
    sleep 1
  done
  return 1
}
shot() { adb exec-out screencap -p > "$out/$1.png"; }
keyboard_shown() { adb shell dumpsys input_method | grep -q 'mInputShown=true'; }
diagnose() {
  echo "--- $1"
  adb shell dumpsys input_method | grep -E 'mInputShown|mCurMethodId|mImeWindowVis' || true
  adb shell am get-config | head -1
  adb shell settings get secure show_ime_with_hard_keyboard
  adb logcat -d -s TypeoffIme | tail -4
}

adb install app/build/outputs/apk/release/app-release.apk
adb logcat -c
# 先看默认的英文界面，再切到中文跑后面的步骤
adb shell am start -W -n $pkg/$pkg.ui.SettingsActivity
sleep 5
shot 0-onboarding-en
adb shell cmd locale set-app-locales $pkg --locales zh-CN
sleep 3
adb shell am start -W -n $pkg/$pkg.ui.SettingsActivity
sleep 3
shot 1-onboarding

adb shell pm grant $pkg android.permission.RECORD_AUDIO
# 模拟器内存小，整理开关默认关闭，这里打开以便覆盖整理引擎
find_on_page '开始下载' >/dev/null
unchecked=$(locate 'checkable="true" checked="false"')
if [ -n "$unchecked" ]; then
  adb shell input tap $unchecked
  sleep 1
fi
adb shell input tap $(find_on_page '开始下载')
sleep 8
shot 2-downloading
for _ in $(seq 1 90); do
  [ -n "$(locate '下载模型  ✓')" ] && break
  sleep 10
done
test -n "$(locate '下载模型  ✓')"

adb shell ime enable $ime
adb shell ime set $ime
# 模拟器带电脑键盘，按手机的情况允许弹出屏幕键盘
adb shell settings put secure show_ime_with_hard_keyboard 1
adb shell am start -W -n $pkg/$pkg.ui.SettingsActivity
sleep 4
# 确认当前输入法确实是本应用，否则后面的截图测的是系统键盘
adb shell settings get secure default_input_method | grep -F $pkg
shot 3-ready
adb shell input tap $(find_on_page '点这里弹出键盘')
sleep 6
diagnose "默认设置" | tee $out/keyboard.txt
if ! keyboard_shown; then
  # 模拟器可能把电脑键盘当作实体键盘，按手机的情况打开屏幕键盘再试
  adb shell settings put secure show_ime_with_hard_keyboard 1
  adb shell input keyevent BACK
  sleep 2
  adb shell am start -W -n $pkg/$pkg.ui.SettingsActivity
  sleep 2
  adb shell input tap $(find_on_page 'class="android.widget.EditText"')
  sleep 6
  diagnose "打开 show_ime_with_hard_keyboard 后" | tee -a $out/keyboard.txt
fi
shot 4-keyboard-light
keyboard_shown

# uiautomator 看不到键盘窗口，按布局推算按钮位置（pixel_6：1080x2400，420dpi）
talk="540 1909"
adb shell input swipe $talk $talk 4000 &
sleep 2
shot 5-recording
wait
sleep 25
shot 6-after-release
adb shell settings get secure default_input_method | grep -F $pkg
# 模拟器麦克风是静音的：占位提示还在，说明没有凭空写出文字
test -n "$(locate '点这里弹出键盘')"

# 键盘内部按坐标点（pixel_6 1080x2400）。语音界面的地球键在左下，切到拼音键盘
adb shell input tap 76 2193
sleep 4
shot 6b-pinyin
# 输入 nihao 再按空格，应当上屏“你好”
for point in "755 2051" "805 1767" "645 1909" "121 1909" "911 1767"; do adb shell input tap $point; done
sleep 1
shot 6c-candidates
adb shell input tap 586 2193
sleep 2
adb shell uiautomator dump /sdcard/ui.xml >/dev/null
adb exec-out cat /sdcard/ui.xml | grep -q 'text="你好'
# 地球键切到英文键盘；helo 加空格应纠正为 hello
adb shell input tap 223 2193
sleep 4
shot 6d-english
for point in "645 1909" "275 1767" "959 1909" "911 1767"; do adb shell input tap $point; done
adb shell input tap 586 2193
sleep 2
shot 6e-typed
adb shell uiautomator dump /sdcard/ui.xml >/dev/null
adb exec-out cat /sdcard/ui.xml | grep -iq 'hello '
# 左上角功能面板
adb shell input tap 79 1628
sleep 2
shot 6f-menu
adb shell input tap 79 1628

adb shell cmd uimode night yes
sleep 6
adb shell input tap $(find_on_page 'class="android.widget.EditText"')
sleep 5
shot 7-keyboard-dark
keyboard_shown
adb shell settings get secure default_input_method | grep -F $pkg

# 录音笔记：首页、开始录音、停止
adb shell pm grant $pkg android.permission.POST_NOTIFICATIONS
adb shell am start -W -n $pkg/$pkg.ui.NotesActivity
sleep 4
shot 8-notes
adb shell input tap 540 2150
sleep 8
shot 9-recording
# 计时器一直刷新，uiautomator 等不到界面静止，按坐标点停止按钮
adb shell input tap 540 2169
sleep 10
shot 10-note
adb shell input keyevent BACK
sleep 2
shot 11-grid
adb shell input tap $(locate 'text="写笔记"')
sleep 3
adb shell input text "memo_from_test"
sleep 2
shot 12-memo
adb shell input keyevent BACK
sleep 1
adb shell input keyevent BACK
sleep 3
shot 13-home

adb logcat -d > $out/logcat.txt
# 模拟器里的系统应用也会报原生库错误，只看本应用的
if { grep -A3 'FATAL EXCEPTION' $out/logcat.txt | grep -F "$pkg"; } ||
  grep -E "(UnsatisfiedLinkError|Fatal signal).*typeoff|(ASR|Polish|Recording|Diarization)( load)? failed" $out/logcat.txt; then
  echo "app error"; exit 1
fi
