# Remove the live-tuning keys when the module is removed.
for k in $(settings list global 2>/dev/null | sed -n 's/^\(ios_[a-z0-9_]*\)=.*/\1/p'); do
  settings delete global "$k" >/dev/null 2>&1
done
