package com.JuGeLiZizzz.cuttree;

import com.mojang.logging.LogUtils;
import dev.ftb.mods.ftbultimine.api.blockbreaking.RegisterBlockBreakHandlerEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(CutTreeMod.MODID)
public class CutTreeMod {
    public static final String MODID = "cuttree";
    public static final Logger LOGGER = LogUtils.getLogger();

    public CutTreeMod(IEventBus modEventBus, ModContainer modContainer) {
        // 注册 COMMON 配置为 cut_tree-common.toml，并在加载/重载时刷新运行时缓存
        modContainer.registerConfig(ModConfig.Type.COMMON, CutTreeConfig.SPEC, "cut_tree-common.toml");
        modEventBus.addListener(CutTreeConfig::onConfigLoad);
        modEventBus.addListener(CutTreeConfig::onConfigReload);

        // 仅注册一次 FTB Ultimine 官方连锁破坏监听钩子（无 Mixin）
        RegisterBlockBreakHandlerEvent.REGISTER.register(registry ->
                registry.registerHandler(new CutTreeBreakHandler())
        );

        // 注册分 Tick 队列与停服清理监听
        NeoForge.EVENT_BUS.addListener(LeafBreakExecutor::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(LeafBreakExecutor::onServerStopping);

        LOGGER.info("CUT-Tree initialized.");
    }
}
