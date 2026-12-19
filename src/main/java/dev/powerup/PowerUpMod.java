package dev.powerup;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod(PowerUpMod.MOD_ID)
public final class PowerUpMod {
    public static final String MOD_ID = "powerup";
    public static final Logger LOGGER = LogUtils.getLogger();

    public PowerUpMod() {
        LOGGER.info("Power Up! initialized");
    }
}
