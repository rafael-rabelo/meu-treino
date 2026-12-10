#!/bin/bash
# Teste do app do relógio num emulador Wear OS, com o servidor de demonstração.
set -x
OUT=shots; mkdir -p $OUT
PKG=br.rabelo.meutreino
adb wait-for-device
adb shell wm size
adb install -r meu-treino-relogio.apk
adb shell pm grant $PKG android.permission.BODY_SENSORS || true
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell settings put system screen_off_timeout 600000
shot() { sleep 1.5; adb exec-out screencap -p > "$OUT/$1.png"; }
tap_text() {  # toca no primeiro elemento cujo texto contém $1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > ui.xml
  b=$(python3 - "$1" <<'PY'
import re,sys
x=open('ui.xml',encoding='utf-8').read(); t=sys.argv[1]
for m in re.finditer(r'<node [^>]*>', x):
    n=m.group(0); tx=re.search(r' text="([^"]*)"',n); cd=re.search(r' content-desc="([^"]*)"',n)
    s=(tx.group(1) if tx else '')+'|'+(cd.group(1) if cd else '')
    if t in s:
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds="([^"]*)"',n).group(1))))
        print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
)
  echo "tap '$1' -> $b"
  if [ -n "$b" ]; then adb shell input tap $b; return 0; fi
  cp ui.xml "$OUT/ui-missing-$(date +%s).xml"
  if [ -z "$2" ]; then ensure_app; tap_text "$1" retry; fi
}
ensure_app() {  # o emulador às vezes reinicia a interface ("Starting…") e manda o app para trás
  for k in $(seq 1 24); do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb shell cat /sdcard/ui.xml | grep -q "starting_screen" || break
    sleep 5
  done
  if ! adb shell dumpsys activity activities | grep -q "topResumedActivity.*$PKG"; then
    echo "app foi para trás: reabrindo"; adb shell am start -W -n $PKG/.MainActivity; sleep 4
  fi
}
sleep 60   # o Wear OS termina de configurar depois do boot
# espera o Wear OS terminar de iniciar ("Starting…")
for k in $(seq 1 60); do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  if ! adb shell cat /sdcard/ui.xml | grep -q "starting_screen"; then echo "sysui pronto ($k)"; break; fi
  sleep 5
done
shot 00-antes
for k in 1 2 3; do
  adb shell am start -W -n $PKG/.MainActivity --es url "http://10.0.2.2:8080/exec?key=TESTE"
  sleep 6
  if adb shell dumpsys activity activities | grep -q "topResumedActivity.*$PKG"; then echo "app na frente"; break; fi
done
adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | head -3
shot 01-inicio
tap_text "Hoje"; shot 02-aquecimento
tap_text "✓"; shot 02b-mobilidade
tap_text "✓"; shot 03-exercicio1
tap_text "+"; tap_text "+"; shot 04-carga-ajustada
tap_text "✓"; shot 05-descanso
tap_text "»"; shot 06-serie2
tap_text "⋯"; shot 07-menu
tap_text "Pular para o próximo"; sleep 1; tap_text "⋯"; tap_text "Pular para o próximo"; shot 08-bloco-rosca
tap_text "✓"; shot 09-bloco-triceps-sem-descanso
tap_text "✓"; shot 10-descanso-rodada
tap_text "»"; shot 11-rodada2
tap_text "⋯"; tap_text "Encerrar"; sleep 4; shot 12-fim
tap_text "OK"; sleep 3; shot 13-inicio-depois
# toca de novo para conferir o rodízio (deve sugerir o Treino 2) e a carga lembrada
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity; sleep 6; shot 14-reaberto
adb logcat -d -t 400 | grep -iE "meutreino|AndroidRuntime|FATAL" > $OUT/logcat.txt || true
echo done
