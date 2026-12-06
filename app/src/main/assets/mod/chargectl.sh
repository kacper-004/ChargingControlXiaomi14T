#!/system/bin/sh
# Usage: chargectl.sh set <auto|w18|w33|max> | guard <0.1C> | status | probe | daemon
: ${CFG:=/data/adb/chargectl}
: ${MOD:=/data/adb/modules/chargectl}
: ${PS:=/sys/class/power_supply/battery}

mkdir -p $CFG/orig
if [ "$(cat $CFG/conf_version 2>/dev/null)" != "$(cat $MOD/conf_version 2>/dev/null)" ]; then
  [ -f $CFG/nodes.conf ] && mv $CFG/nodes.conf $CFG/nodes.conf.bak
  [ -f $CFG/profiles.conf ] && mv $CFG/profiles.conf $CFG/profiles.conf.bak
  cat $MOD/conf_version > $CFG/conf_version
fi
[ -f $CFG/nodes.conf ] || cp $MOD/nodes.conf $CFG/nodes.conf
[ -f $CFG/profiles.conf ] || cp $MOD/profiles.conf $CFG/profiles.conf
[ -f $CFG/mode ] || echo auto > $CFG/mode
[ -f $CFG/guard ] || echo 440 > $CFG/guard
. $CFG/profiles.conf

key() { echo "$1" | tr '/' '_'; }

set_limit() {
  grep '^limit ' $CFG/nodes.conf | while read -r _ p; do
    [ -e "$p" ] || continue
    o=$CFG/orig/$(key "$p")
    [ -f "$o" ] || cat "$p" > "$o"
    echo "$1" > "$p" 2>/dev/null
  done
}

restore_limit() {
  grep '^limit ' $CFG/nodes.conf | while read -r _ p; do
    o=$CFG/orig/$(key "$p")
    [ -f "$o" ] && cat "$o" > "$p" 2>/dev/null
  done
}

set_thermal() { # $1 = lift | normal
  grep '^thermal ' $CFG/nodes.conf | while read -r _ p a b; do
    [ -e "$p" ] || continue
    if [ "$1" = lift ]; then echo "$a" > "$p" 2>/dev/null
    elif [ "$b" != "-" ]; then echo "$b" > "$p" 2>/dev/null; fi
  done
}

# Closed loop: steer battery current so that V*I matches target (mW)
regulate() {
  T=$1
  s=$(cat $PS/status 2>/dev/null)
  v=$(cat $PS/voltage_now 2>/dev/null); i=$(cat $PS/current_now 2>/dev/null)
  [ -z "$v" ] && v=4000000
  [ -z "$i" ] && i=0
  [ "$i" -lt 0 ] && i=$((0 - i))
  vm=$((v / 1000)); [ "$vm" -lt 3000 ] && vm=4000
  am=$((i / 1000))
  p=$((am * vm / 1000))
  LMAX=$((T * 6 / 7)); [ "$LMAX" -gt $((MAX / 1000)) ] && LMAX=$((MAX / 1000))
  L=$(cat $CFG/lim_ma 2>/dev/null)
  if [ -z "$L" ]; then
    L=$((T * 1000 / vm))
  elif [ "$s" = Charging ] && [ "$p" -gt 500 ]; then
    if [ $((p * 100)) -lt $((T * 95)) ] || [ $((p * 100)) -gt $((T * 105)) ]; then
      n=$((L * T / p)); lo=$((L * 70 / 100)); hi=$((L * 130 / 100))
      [ "$n" -lt "$lo" ] && n=$lo
      [ "$n" -gt "$hi" ] && n=$hi
      L=$n
    fi
  fi
  [ "$L" -gt "$LMAX" ] && L=$LMAX
  [ "$L" -lt 1000 ] && L=1000
  echo $L > $CFG/lim_ma
  set_limit $((L * 1000))
}

apply() {
  case "$1" in
    auto) restore_limit; set_thermal normal ;;
    w18)  regulate $T18; set_thermal lift ;;
    w33)  regulate $T33; set_thermal lift ;;
    max)  set_limit $MAX; set_thermal lift ;;
  esac
}

status() {
  echo "mode=$(cat $CFG/mode)"
  echo "effective=$(cat $CFG/effective 2>/dev/null)"
  echo "guard=$(cat $CFG/guard)"
  echo "lim_ma=$(cat $CFG/lim_ma 2>/dev/null)"
  for k in temp current_now voltage_now status capacity; do
    echo "$k=$(cat $PS/$k 2>/dev/null)"
  done
  P=/sys/class/power_supply
  echo "in_mv=$(cat $P/usb/voltage_now 2>/dev/null)"
  echo "in_ma=$(( $(cat $P/cp_master/current_now 2>/dev/null || echo 0) + $(cat $P/cp_slave/current_now 2>/dev/null || echo 0) ))"
  echo "dbg=ccl:$(cat $P/battery/charge_control_limit 2>/dev/null) tremove:$(cat $P/usb/thermal_remove 2>/dev/null) qct:$(cat $P/usb/quick_charge_type 2>/dev/null) tstate:$(cat /sys/class/thermal/thermal_message/temp_state 2>/dev/null) cc:$(cat $P/battery/constant_charge_current 2>/dev/null)"
  grep '^limit ' $CFG/nodes.conf | while read -r _ p; do
    if [ -e "$p" ]; then echo "node=$p val=$(cat "$p" 2>/dev/null)"; else echo "node=$p MISSING"; fi
  done
}

probe() {
  for d in /sys/class/power_supply/*; do
    for f in "$d"/*; do
      n=${f##*/}
      case "$n" in
        *current*|*limit*|*charg*|*suspend*|*thermal*|*fcc*|*input*)
          [ -f "$f" ] || continue
          w=""; [ -w "$f" ] && w=" [W]"
          echo "$f = $(head -c 40 "$f" 2>/dev/null | tr '\n' ' ')$w" ;;
      esac
    done
  done
  for f in /sys/class/thermal/thermal_message/*; do
    [ -f "$f" ] || continue
    w=""; [ -w "$f" ] && w=" [W]"
    echo "$f = $(head -c 40 "$f" 2>/dev/null | tr '\n' ' ')$w"
  done
  ls -d /proc/mtk_battery_cmd /proc/mtk_batoc_throttling 2>/dev/null
}

daemon() {
  p=$(cat $CFG/daemon.pid 2>/dev/null)
  if [ -n "$p" ] && [ "$p" != "$$" ] && grep -q chargectl /proc/$p/cmdline 2>/dev/null; then exit 0; fi
  echo $$ > $CFG/daemon.pid
  guarded=0
  while :; do
    m=$(cat $CFG/mode); t=$(cat $PS/temp 2>/dev/null); g=$(cat $CFG/guard)
    [ -z "$t" ] && t=0
    eff=$m
    if [ "$m" = auto ]; then
      guarded=0
    elif [ "$t" -ge "$g" ]; then
      guarded=1; eff=auto
    elif [ "$guarded" = 1 ] && [ "$t" -gt $((g - 30)) ]; then
      eff=auto
    else
      guarded=0
    fi
    echo "$eff" > $CFG/effective
    apply "$eff"
    if [ "$eff" = auto ]; then sleep 10; else sleep 3; fi
  done
}

case "$1" in
  set)    rm -f $CFG/lim_ma; echo "$2" > $CFG/mode; echo "$2" > $CFG/effective; apply "$2" ;;
  guard)  echo "$2" > $CFG/guard ;;
  status) status ;;
  probe)  probe ;;
  daemon) daemon ;;
esac
