#!/usr/bin/env bash
# Lighting Star na Ubuntu - instalacja (uruchom zwykłym użytkownikiem, nie jako root).
# Użycie: bash install.sh
# Co robi:
#  - instaluje mpv (odtwarzacz), zenity (okno wyboru pliku), git i Pythona (apt, raz)
#  - pobiera aplikację z GitHuba do ~/.local/share/leox-player/app
#  - tworzy osobne środowisko Pythona z Kivy, yt-dlp, mutagen, certifi, qrcode
#  - dodaje skrót "Lighting Star" w menu aplikacji i polecenie leox-player
#  - każde uruchomienie najpierw pobiera najnowszą wersję z GitHuba (automatyczna aktualizacja)
set -euo pipefail

REPO="https://github.com/leox1111111/leox-player"
BASE="$HOME/.local/share/leox-player"
APP="$BASE/app"
VENV="$BASE/venv"
BIN="$HOME/.local/bin"

if [ "$(id -u)" -eq 0 ]; then
  echo "Uruchom bez sudo (zwykłym użytkownikiem) - o hasło zapyta tylko apt." >&2
  exit 1
fi

echo "== Pakiety systemowe"
sudo apt-get update -qq
sudo apt-get install -y -qq git mpv zenity libnotify-bin x11-xserver-utils python3 python3-venv python3-pip \
  libmtdev1 xclip libgl1 libsdl2-2.0-0 >/dev/null

echo "== Aplikacja"
mkdir -p "$BASE" "$BIN" "$HOME/.local/share/applications" "$HOME/.config"
if [ -d "$APP/.git" ]; then
  git -C "$APP" pull -q --ff-only
else
  git clone -q --depth 1 "$REPO" "$APP"
fi

echo "== Python (może potrwać kilka minut)"
[ -d "$VENV" ] || python3 -m venv "$VENV"
"$VENV/bin/pip" install -q --upgrade pip
"$VENV/bin/pip" install -q "kivy[base]==2.3.1" yt-dlp mutagen certifi qrcode
"$VENV/bin/pip" install -q ffpyplayer || echo "(ffpyplayer nie wszedł - filmy w aplikacji mogą nie działać)"

echo "== Polecenie leox-player"
cat > "$BIN/leox-player" <<EOF
#!/usr/bin/env bash
# Lighting Star - start z automatyczną aktualizacją z GitHuba
APP="$APP"
VENV="$VENV"
timeout 15 git -C "\$APP" pull -q --ff-only >/dev/null 2>&1 || true
STAMP="$BASE/.ytdlp-update"
if [ ! -f "\$STAMP" ] || [ -n "\$(find "\$STAMP" -mtime +3 2>/dev/null)" ]; then
  (timeout 120 "\$VENV/bin/pip" install -q -U yt-dlp >/dev/null 2>&1 && touch "\$STAMP") &
fi
cd "\$APP"
export SDL_VIDEO_X11_WMCLASS=leox-player
exec "\$VENV/bin/python" main.py "\$@"
EOF
chmod +x "$BIN/leox-player"

echo "== Skrót w menu"
cat > "$HOME/.local/share/applications/leox-player.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Lighting Star
Comment=Muzyka, YouTube, radio i czat
Exec=$BIN/leox-player
Icon=$APP/ubuntu/leox-desktop.png
Terminal=false
Categories=AudioVideo;Audio;Player;
StartupWMClass=leox-player
Keywords=muzyka;music;youtube;radio;player;
EOF
update-desktop-database "$HOME/.local/share/applications" >/dev/null 2>&1 || true

echo
echo "Gotowe. Uruchom: Lighting Star w menu aplikacji albo polecenie: leox-player"
echo "Odinstalowanie: bash $APP/ubuntu/uninstall.sh"
case ":$PATH:" in *":$BIN:"*) ;; *) echo "(Jeśli polecenie nie działa, wyloguj się i zaloguj ponownie.)";; esac
