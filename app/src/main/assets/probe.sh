#!/system/bin/sh
# 旁路供电探测脚本，由 App 以 root 身份调用：probe | snap
MODE="${1:-probe}"

read_val() {
  timeout 1 cat "$1" 2>/dev/null | tr '\n' ' ' | head -c 160
}

dump_settings() {
  settings list system 2>/dev/null | while IFS= read -r l; do echo "settings.system/$l"; done
  settings list secure 2>/dev/null | while IFS= read -r l; do echo "settings.secure/$l"; done
  settings list global 2>/dev/null | while IFS= read -r l; do echo "settings.global/$l"; done
}

dump_power_supply() {
  for d in /sys/class/power_supply/*; do
    [ -d "$d" ] || continue
    for f in "$d"/*; do
      [ -f "$f" ] || continue
      v=$(read_val "$f")
      [ -n "$v" ] && echo "$f=$v"
    done
  done
}

dump_oplus_chg() {
  [ -d /sys/class/oplus_chg ] || return 0
  find /sys/class/oplus_chg -maxdepth 3 -type f 2>/dev/null | while IFS= read -r f; do
    v=$(read_val "$f")
    [ -n "$v" ] && echo "$f=$v"
  done
}

case "$MODE" in
  snap)
    echo "##SNAP##"
    dump_settings
    dump_power_supply
    dump_oplus_chg
    ;;
  probe)
    echo "## 身份 ##"
    id
    echo
    echo "## 系统版本 ##"
    for p in ro.product.model ro.product.device ro.build.display.id ro.build.version.release \
             ro.build.version.oplusrom ro.build.version.ota ro.boot.verifiedbootstate; do
      echo "$p = $(getprop $p)"
    done
    echo "selinux = $(getenforce)"
    echo
    echo "## power_supply 目录 ##"
    ls -l /sys/class/power_supply/ 2>/dev/null
    echo
    echo "## battery 节点与权限 ##"
    ls -l /sys/class/power_supply/battery/ 2>/dev/null
    echo
    echo "## oplus_chg 顶层 ##"
    ls -l /sys/class/oplus_chg/ 2>/dev/null
    echo
    echo "## 充电相关 settings ##"
    settings list system 2>/dev/null | grep -iE 'bypass|charg|batt|protect|power|vooc|suspend'
    settings list secure 2>/dev/null | grep -iE 'bypass|charg|batt|protect|power|vooc|suspend'
    settings list global 2>/dev/null | grep -iE 'bypass|charg|batt|protect|power|vooc|suspend'
    echo
    echo "## 相关系统服务 ##"
    dumpsys -l 2>/dev/null | grep -iE 'batt|charg|oplus|power'
    echo
    echo "## dumpsys battery ##"
    dumpsys battery 2>/dev/null
    echo
    echo "## 充电相关进程 ##"
    ps -A 2>/dev/null | grep -iE 'oplus|charg|batt' | head -20
    echo
    echo "## 候选控制节点 ##"
    for f in /sys/class/power_supply/battery/input_suspend \
             /sys/class/power_supply/battery/op_disable_charge \
             /sys/class/power_supply/battery/charging_enabled \
             /sys/class/power_supply/battery/battery_charging_enabled \
             /sys/class/power_supply/battery/charge_control_limit \
             /sys/class/power_supply/battery/constant_charge_current; do
      if [ -e "$f" ]; then
        echo "$f = $(read_val "$f")  perm: $(ls -l "$f" | cut -d' ' -f1,3,4)"
      fi
    done
    ;;
  *)
    echo "unknown mode: $MODE"
    exit 2
    ;;
esac
