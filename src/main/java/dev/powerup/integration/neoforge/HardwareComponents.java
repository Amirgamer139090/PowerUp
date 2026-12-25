package dev.powerup.integration.neoforge;

import com.mojang.serialization.Codec;
import dev.powerup.PowerUpMod;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;

public final class HardwareComponents {
    public static final Identifier INSTANCE_ID = Identifier.fromNamespaceAndPath(PowerUpMod.MOD_ID,
            "hardware_component_instance");
    public static final DataComponentType<String> INSTANCE = DataComponentType.<String>builder()
            .persistent(Codec.STRING)
            .networkSynchronized(ByteBufCodecs.STRING_UTF8)
            .build();

    private HardwareComponents() {
    }
}
