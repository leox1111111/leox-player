#!/usr/bin/env bash
# Lighting Star na Ubuntu - odinstalowanie (muzyka w ~/Music zostaje).
# Użycie: bash uninstall.sh            - usuwa program, zostawia konto, playlisty i ustawienia
#         bash uninstall.sh --wszystko - usuwa też dane aplikacji (~/.config/muzyka)
set -u
rm -f "$HOME/.local/bin/leox-player" "$HOME/.local/share/applications/leox-player.desktop"
rm -rf "$HOME/.local/share/leox-player"
update-desktop-database "$HOME/.local/share/applications" >/dev/null 2>&1 || true
if [ "${1:-}" = "--wszystko" ]; then
  rm -rf "$HOME/.config/muzyka"
  echo "Usunięto program i dane aplikacji. Muzyka w ~/Music została."
else
  echo "Usunięto program. Konto, playlisty i ustawienia zostały (~/.config/muzyka), muzyka w ~/Music też."
fi
