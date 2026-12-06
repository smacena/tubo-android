#!/bin/bash
# Acrescenta ao .deb gerado pelo jpackage o que o Tubo precisa do sistema:
# VLC (toca os vídeos), ffmpeg (junta áudio e vídeo nos downloads) e, se houver, o notify-send.
set -euo pipefail
deb="$1"
work="$(mktemp -d)"
dpkg-deb -R "$deb" "$work/pkg"
control="$work/pkg/DEBIAN/control"
sed -i -e :a -e '/^\n*$/{$d;N;ba' -e '}' "$control"   # tira linhas em branco do fim
sed -i 's/^Depends: \(.*\)$/Depends: \1, vlc, ffmpeg/' "$control"
grep -q '^Recommends:' "$control" || printf 'Recommends: libnotify-bin\n' >> "$control"
# Liga a janela ao atalho (a barra de tarefas mostra "Tubo" com o ícone, em vez do nome da classe)
for d in $(find "$work/pkg" -type f -name '*.desktop'); do
    grep -q '^StartupWMClass=' "$d" || printf 'StartupWMClass=Tubo\n' >> "$d"
done
dpkg-deb -Zxz -b "$work/pkg" "$deb.new" >/dev/null
mv "$deb.new" "$deb"
rm -rf "$work"
