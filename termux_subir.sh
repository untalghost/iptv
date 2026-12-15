#!/data/data/com.termux/files/usr/bin/bash
# Uso: bash termux_subir.sh "mensaje"
set -e
pkg install -y git gh >/dev/null 2>&1 || true
gh auth status >/dev/null 2>&1 || gh auth login
U=$(gh api user -q .login)
git config --global user.name  >/dev/null || git config --global user.name "$U"
git config --global user.email >/dev/null || git config --global user.email "$U@users.noreply.github.com"
[ -d .git ] || git init -b main
git add -A
git commit -m "${1:-build}" || true
if ! git remote get-url origin >/dev/null 2>&1; then
  gh repo create iptv-lite --public --source=. --remote=origin --push
else
  git push -u origin main
fi
# Clave de firma (una sola vez)
if [ -f signing/keystore.b64 ] && ! gh secret list | grep -q KS_B64; then
  gh secret set KS_B64 < signing/keystore.b64
  gh secret set KS_PASS < signing/pass.txt
  echo "Clave de firma guardada. Relanzando build firmado..."
  gh workflow run build.yml
fi
sleep 10
gh run watch "$(gh run list -L1 --json databaseId -q '.[0].databaseId')" --exit-status
termux-setup-storage 2>/dev/null || true
gh release download latest -p 'IPTV-Lite.apk' --clobber -D ~/storage/downloads 2>/dev/null \
  && echo "APK en Descargas" || echo "Descarga el APK desde GitHub > Releases"
