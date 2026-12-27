package me.dinaster85.flashbackcontainers;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;

// The creative screen: which tab, how far it is scrolled and what is typed in the search box.
// The items on screen are recorded like any other container's.
public record CreativeState(Identifier tab, float scrollOffs, String search) {

    public static void encode(RegistryFriendlyByteBuf buf, CreativeState state) {
        buf.writeIdentifier(state.tab);
        buf.writeFloat(state.scrollOffs);
        buf.writeUtf(state.search);
    }

    public static CreativeState decode(RegistryFriendlyByteBuf buf) {
        return new CreativeState(buf.readIdentifier(), buf.readFloat(), buf.readUtf());
    }
}
