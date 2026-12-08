package cloudskinloader.verification;

import cloudskinloader.bootstrap.transformer.RuntimeVersion;
import cloudskinloader.bootstrap.transformer.TransformationRule;
import cloudskinloader.bootstrap.transformer.TransformationRuleProvider;
import cloudskinloader.bootstrap.transformer.patch.RenderPatch;
import cloudskinloader.bootstrap.transformer.patch.SkinManagerPatch;
import cloudskinloader.bootstrap.transformer.patch.SkinTexturePatch;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;
import static org.junit.Assert.*;

/** 1.21.11 使用协议774；不可误选26.x的渲染和SessionService分支。 */
public class Forge12111VersionContractTest {
    @Test public void minecraft12111RendersTabWithGuiGraphics() {
        Set<String> rules = selected(new RenderPatch());
        assertTrue(rules.contains("cloudskinloader:render-patch/player-tab-overlay.render.v3"));
        assertFalse(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v1"));
        assertFalse(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v2"));
    }

    @Test public void minecraft12111UsesServicesAndMinecraftSessionService() {
        Set<String> rules = selected(new SkinManagerPatch());
        assertTrue(rules.contains("cloudskinloader:skin-manager-patch/skin-manager.constructor.v5"));
        assertTrue(rules.contains("cloudskinloader:skin-manager-patch/skin-manager-1.lambda-load-0.v3"));
        assertFalse(rules.contains("cloudskinloader:skin-manager-patch/skin-manager-1.lambda-load-0.v4"));
    }

    @Test public void minecraft12111UsesDownloadedTextureLambda() {
        Set<String> rules = selected(new SkinTexturePatch());
        assertTrue(rules.contains("cloudskinloader:skin-texture-patch/skin-texture-downloader.process-legacy-skin.v2"));
        assertFalse(rules.contains("cloudskinloader:skin-texture-patch/skin-texture-downloader.process-legacy-skin.v1"));
        assertTrue(rules.contains("cloudskinloader:skin-texture-patch/skin-texture-downloader.then-compose"));
    }

    @Test public void minecraft12111UsesRenamedCapeRenderTypes() {
        Set<String> rules = selected(new RenderPatch());
        assertTrue(rules.contains("cloudskinloader:render-patch/cape-layer.submit.v2"));
        assertFalse(rules.contains("cloudskinloader:render-patch/cape-layer.submit.v1"));
    }

    private static Set<String> selected(TransformationRuleProvider provider) {
        return provider.getTransformationRules().stream()
            .filter(rule -> rule.getVersionSelector().matches(new RuntimeVersion(774, 4671)))
            .map(TransformationRule::getId).collect(Collectors.toSet());
    }
}
