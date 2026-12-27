package me.dinaster85.flashbackcontainers;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.crafting.display.SlotDisplay;

import java.util.ArrayList;
import java.util.List;

// The grid of possible results. The server sends the recipes in their own packet, which Flashback doesn't record.
public record StonecutterState(List<SlotDisplay> options, float scrollOffs, int startIndex) {

    public static void encode(RegistryFriendlyByteBuf buf, StonecutterState state) {
        buf.writeVarInt(state.options.size());
        for (SlotDisplay option : state.options) {
            SlotDisplay.STREAM_CODEC.encode(buf, option);
        }
        buf.writeFloat(state.scrollOffs);
        buf.writeVarInt(state.startIndex);
    }

    public static StonecutterState decode(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        List<SlotDisplay> options = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            options.add(SlotDisplay.STREAM_CODEC.decode(buf));
        }
        return new StonecutterState(List.copyOf(options), buf.readFloat(), buf.readVarInt());
    }
}
