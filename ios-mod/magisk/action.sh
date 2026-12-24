# Magisk / KernelSU "Action" button: cycle slow motion 1x -> 3x -> 8x -> 1x
CUR=$(settings get global ios_anim_slowmo)
case "$CUR" in
  3|3.0) NEXT=8 ;;
  8|8.0) NEXT=1 ;;
  *) NEXT=3 ;;
esac
settings put global ios_anim_slowmo "$NEXT"
echo "iOS motion slow-motion factor: ${NEXT}x"
