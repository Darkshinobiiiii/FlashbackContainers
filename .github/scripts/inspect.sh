#!/usr/bin/env bash
# Member signatures of the Minecraft classes the addon touches (no code, signatures and call names only)
mkdir -p ci-out
JAR=""
for j in $(find ~/.gradle/caches/fabric-loom .gradle -name '*.jar' 2>/dev/null); do
  if unzip -l "$j" 2>/dev/null | grep -q 'net/minecraft/client/gui/Gui.class'; then JAR="$j"; break; fi
done
[ -z "$JAR" ] && { echo "no minecraft jar" > ci-out/signatures.txt; exit 0; }
for c in \
  net.minecraft.world.inventory.StonecutterMenu \
  net.minecraft.client.gui.screens.inventory.StonecutterScreen \
  net.minecraft.world.item.crafting.SelectableRecipe \
  'net.minecraft.world.item.crafting.SelectableRecipe$SingleInputSet' \
  'net.minecraft.world.item.crafting.SelectableRecipe$SingleInputEntry' \
  net.minecraft.world.item.crafting.StonecutterRecipe \
  net.minecraft.world.item.crafting.display.SlotDisplay \
  net.minecraft.world.inventory.LecternMenu \
  net.minecraft.client.gui.screens.inventory.LecternScreen \
  net.minecraft.client.gui.screens.inventory.BookViewScreen \
  net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen \
  net.minecraft.client.gui.screens.inventory.AbstractContainerScreen \
  net.minecraft.world.inventory.AbstractContainerMenu \
  net.minecraft.client.gui.screens.Screen \
  net.minecraft.client.gui.Gui \
; do
  javap -p -cp "$JAR" "$c"
done > ci-out/signatures.txt 2>&1
for c in net.minecraft.client.gui.Gui net.minecraft.client.gui.screens.Screen; do
  javap -p -c -cp "$JAR" "$c" | awk '/^  [a-zA-Z].*extractRenderState[A-Za-z]*\(.*;$/{p=1;print;next} /^$/{p=0} p && /invoke/{sub(/.*\/\/ /,"");print "      " $0}'
done > ci-out/draw-order.txt 2>&1
