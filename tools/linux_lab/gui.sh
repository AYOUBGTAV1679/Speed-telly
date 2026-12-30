# helpers: gclick X Y (window-local coordinates), gshot NAME, gkey KEY
export DISPLAY=:99
WID=$(xdotool search --name "Minecraft 1.8.9" | head -1)
GEO=$(xdotool getwindowgeometry --shell $WID); eval "$GEO"; OX=$X; OY=$Y
gclick() { xdotool mousemove $((OX+$1)) $((OY+$2)); sleep 0.3; xdotool click 1; sleep ${3:-1.5}; }
gshot()  { import -window root /tmp/shot_$1.png; }
gkey()   { xdotool key $1; sleep 0.4; }
gtype()  { xdotool type --delay 40 "$1"; sleep 0.3; xdotool key Return; sleep 1.2; }
