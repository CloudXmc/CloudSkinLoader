package cloudskinloader.verification;

import cloudskinloader.bootstrap.transformer.RuntimeVersion;
import cloudskinloader.bootstrap.transformer.TransformationRule;
import cloudskinloader.bootstrap.transformer.VersionSelector;
import cloudskinloader.bootstrap.transformer.patch.RenderPatch;
import cloudskinloader.bootstrap.transformer.patch.SkinManagerPatch;
import org.junit.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

/** 断言官方协议边界的行为，防止新旧 API 分支同时选中。 */
public class TargetVersionRulesTest {
    @Test public void blankSelectorIncludesAllVersions() {
        assertTrue(new VersionSelector("").matches(new RuntimeVersion(775, 0)));
        assertTrue(new VersionSelector(null).matches(new RuntimeVersion(777, 0)));
    }

    @Test public void exactProtocolDoesNotIncludeNeighbors() {
        VersionSelector selector = new VersionSelector("775");
        assertFalse(selector.matches(new RuntimeVersion(774, 0)));
        assertTrue(selector.matches(new RuntimeVersion(775, 0)));
        assertFalse(selector.matches(new RuntimeVersion(776, 0)));
    }

    @Test public void unionDoesNotLoseRangesOrDiscreteValues() {
        VersionSelector selector = new VersionSelector("[775,777],804,[0x40000144,0x40000145]");
        assertTrue(selector.matches(new RuntimeVersion(775, 0)));
        assertTrue(selector.matches(new RuntimeVersion(777, 0)));
        assertFalse(selector.matches(new RuntimeVersion(778, 0)));
        assertTrue(selector.matches(new RuntimeVersion(804, 0)));
        assertTrue(selector.matches(new RuntimeVersion(0x40000144, 0)));
        assertFalse(selector.matches(new RuntimeVersion(0x40000146, 0)));
    }

    @Test public void worldAndProtocolAreBothRequired() {
        VersionSelector selector = new VersionSelector("[775,777]+[100,200]");
        assertTrue(selector.matches(new RuntimeVersion(775, 100)));
        assertFalse(selector.matches(new RuntimeVersion(774, 100)));
        assertFalse(selector.matches(new RuntimeVersion(775, 99)));
        assertFalse(selector.matches(new RuntimeVersion(775, 201)));
    }

    @Test public void minecraft261UsesOldTabOnlineCheck() {
        Set<String> rules = selected(new RenderPatch().getTransformationRules(), 775);
        assertTrue(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v1"));
        assertFalse(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v2"));
    }

    @Test public void minecraft262UsesPacketListenerOnlineCheck() {
        Set<String> rules = selected(new RenderPatch().getTransformationRules(), 776);
        assertFalse(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v1"));
        assertTrue(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v2"));
    }

    @Test public void minecraft263UsesPacketListenerOnlineCheck() {
        Set<String> rules = selected(new RenderPatch().getTransformationRules(), 777);
        assertFalse(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v1"));
        assertTrue(rules.contains("cloudskinloader:render-patch/player-tab-overlay.extract-render-state.v2"));
    }

    @Test public void minecraft261And262UseMinecraftSessionServiceOnly() {
        for (int protocol : new int[]{775, 776}) {
            Set<String> rules = selected(new SkinManagerPatch().getTransformationRules(), protocol);
            assertTrue(rules.contains("cloudskinloader:skin-manager-patch/skin-manager-1.lambda-load-0.v3"));
            assertFalse(rules.contains("cloudskinloader:skin-manager-patch/skin-manager-1.lambda-load-0.v4"));
        }
    }

    @Test public void minecraft263UsesSessionServiceOnly() {
        Set<String> rules = selected(new SkinManagerPatch().getTransformationRules(), 777);
        assertFalse(rules.contains("cloudskinloader:skin-manager-patch/skin-manager-1.lambda-load-0.v3"));
        assertTrue(rules.contains("cloudskinloader:skin-manager-patch/skin-manager-1.lambda-load-0.v4"));
    }

    private static Set<String> selected(List<TransformationRule> rules, int protocol) {
        return rules.stream().filter(rule -> rule.getVersionSelector().matches(new RuntimeVersion(protocol, 0)))
            .map(TransformationRule::getId).collect(Collectors.toSet());
    }
}
