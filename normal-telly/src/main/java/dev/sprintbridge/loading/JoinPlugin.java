package dev.sprintbridge.loading;

import java.util.Map;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

/** Forge 1.8.9 starts the connector thread before posting GuiOpenEvent. */
@IFMLLoadingPlugin.MCVersion("1.8.9")
@IFMLLoadingPlugin.Name("SpeedTellyServerGuard")
@IFMLLoadingPlugin.TransformerExclusions("dev.sprintbridge.loading.")
@IFMLLoadingPlugin.SortingIndex(1100)
public final class JoinPlugin implements IFMLLoadingPlugin {
    @Override public String[] getASMTransformerClass() {
        return new String[] { "dev.sprintbridge.loading.JoinScreenTransformer" };
    }
    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public String getAccessTransformerClass() { return null; }
}
