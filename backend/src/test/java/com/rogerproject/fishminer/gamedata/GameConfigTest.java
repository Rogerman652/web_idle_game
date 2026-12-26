package com.rogerproject.fishminer.gamedata;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.common.web.ApiException;
import com.rogerproject.fishminer.gamedata.persistence.ConfigReleaseMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class GameConfigTest {
    @Test void huntClockIsRequiredOnlyOnTheNewRelease() {
        var config = GameConfig.forTests(ROOT);
        var current = (ObjectNode) config.version("test-v26");
        var duel = object(current, "/duel");
        assertEquals(1000, duel.remove("huntTurnMs").asInt());
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(current));
        duel.put("huntTurnMs", 0);
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(current));
        var old = (ObjectNode) config.version("test-v25");
        object(old, "/duel").put("huntTurnMs", 1000);
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(old));
    }

    @Test void alchemyChecksEveryRouteItsFixedCostsAndHerbReferences() {
        var valid = (ObjectNode) GameConfig.forTests(ROOT).version("test-v25");
        List<Consumer<ObjectNode>> mutations = List.of(
                bad -> bad.remove("alchemy"),
                bad -> object(bad, "/alchemy/formulas").remove("聚灵丹"),
                bad -> object(bad, "/alchemy/herbs/天魂草").put("nature", "未知"),
                bad -> object(bad, "/alchemy/herbs/血灵芝").put("power", 0),
                bad -> {
                    var herbs = object(bad, "/alchemy/herbs");
                    herbs.set("铁锭", herbs.remove("百年凝血草"));
                },
                bad -> object(bad, "/alchemy/furnaces/丹炉").put("capacity", 14),
                bad -> object(bad, "/alchemy/furnaces/三阶丹炉").put("capacity", 16),
                bad -> object(bad, "/alchemy/furnaces/二阶丹炉").put("mainSlots", 2),
                bad -> object(bad, "/alchemy/furnaces/四阶丹炉").put("assistantSlots", 1),
                bad -> object(bad, "/alchemy/formulas/筑基丹/fixed").remove("一阶魔核"),
                bad -> object(bad, "/alchemy/formulas/回血丹/standard/main").put("quantity", 2),
                bad -> object(bad, "/alchemy/formulas/回春丹/standard/guide").put("itemCode", "铁锭"),
                bad -> object(bad, "/alchemy/formulas/生肌丹·进阶/standard/guide").put("itemCode", "回血丹"),
                bad -> {
                    var inputs = object(bad, "/recipes/回春丹·进阶/inputs");
                    inputs.set("回气丹", inputs.remove("回血丹"));
                    object(bad, "/alchemy/formulas/回春丹·进阶/standard/guide").put("itemCode", "回气丹");
                },
                bad -> object(bad, "/items/护心丹").put("guardLimit", 5),
                bad -> object(bad, "/items/澄脉丹").put("value", -1),
                bad -> object(bad, "/items/澄脉丹").put("detox", "true"),
                bad -> object(bad, "/items/开窍丹").put("limit", 0));
        for (var mutation : mutations) {
            var bad = valid.deepCopy();
            mutation.accept(bad);
            assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad));
        }
        var previous = (ObjectNode) GameConfig.forTests(ROOT).version("test-v24");
        previous.set("alchemy", valid.get("alchemy"));
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(previous));
    }

    @Test void duelRequiresCompleteMovesOpponentsAndLegalTemplates() {
        var valid = (ObjectNode) GameConfig.forTests(ROOT).version("test-v23");
        List<Consumer<ObjectNode>> mutations = List.of(
                bad -> bad.remove("duel"),
                bad -> object(bad, "/duel/moves").remove("碎石掌"),
                bad -> object(bad, "/duel/moves/铁布衫").put("shieldPpm", 0),
                bad -> object(bad, "/duel/moves/烈火拳").put("element", "未知"),
                bad -> object(bad, "/duel/opponents").remove("赤焰地窟·核心"),
                bad -> object(bad, "/duel/opponents/灰狼").putArray("pattern").add("错误意图"),
                bad -> object(bad, "/duel/opponents/灰狼").put("par", 0),
                bad -> object(bad, "/duel/commands/SKILL").put("cost", 0),
                bad -> object(bad, "/duel/templates").putArray("稳进").addArray().add("BLOCK").add("BLOCK"),
                bad -> object(bad, "/duel").put("maxTurns", 99));
        for (var mutation : mutations) {
            var bad = valid.deepCopy();
            mutation.accept(bad);
            assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad));
        }
    }

    private static final Path ROOT = Path.of("../game-config");
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path directory;

    @Test
    void trialRejectsArbitrageMissingSlotAndAnEarlyMasterGate() {
        var valid = (ObjectNode) GameConfig.forTests(ROOT).version("test-v11");
        var bad = valid.deepCopy();
        object(bad, "/gearSets/三元玄灵").withArray("promoteCost").set(0, 5);
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad));
        var duplicate = valid.deepCopy();
        object(duplicate, "/secrets/赤焰地窟·熔岩深谷").put("gear", "赤焰灵戒");
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(duplicate));
        var early = valid.deepCopy();
        object(early, "/breakthrough/大斗师").put("seal", "三元试炼印记");
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(early));
    }

    @Test
    void secretTablesRequireAllTiersValidPityAndReachableIngredients() {
        var valid = (ObjectNode) GameConfig.forTests(ROOT).version("test-v10");
        for (var path : List.of("/secrets/赤焰地窟·内域", "/secrets/青木灵谷·核心", "/items/石髓液",
                "/breakthrough/斗灵", "/breakthrough/大斗师")) {
            var bad = valid.deepCopy();
            bad.at(path).requireNonNull();
            ((ObjectNode) bad.at(path)).removeAll();
            assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad));
        }
        var bad = valid.deepCopy();
        object(bad, "/secrets/赤焰地窟·内域").put("pity", 0);
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad));
    }

    @Test
    void difficultyRequiresOrderedLevelsPositiveSpeedAndDecreasingRates() throws IOException {
        var config = (ObjectNode) GameConfig.forTests(ROOT).version("test-v9");
        GameConfigValidator.check(config);
        for (String key : List.of("levels", "speedPpm", "skillXpPpm")) {
            var bad = config.deepCopy();
            object(bad, "/productionDifficulty").remove(key);
            assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad));
        }
        var table = object(config, "/productionDifficulty");
        table.withArray("levels").set(2, 10);
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(config));
        table.withArray("levels").set(2, 20);
        table.withArray("skillXpPpm").set(3, 250000);
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(config));
    }

    @Test
    void rejectsBrokenRoutesEvenWhenTheOtherRecipeStillWorks() {
        var valid = (ObjectNode) GameConfig.forTests(ROOT).version("test-v9");
        for (String key : List.of("生肌丹", "生肌丹·进阶")) {
            var bad = valid.deepCopy();
            object(bad, "/recipes/" + key + "/inputs").put("百年凝血草", 1);
            assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad));
        }
        valid.remove("productionDifficulty");
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(valid));
    }

    @Test
    void plateauRequiresFullTablesAndValidHunting() {
        var valid = GameConfig.forTests(ROOT).version("test-v8");
        for (String path : List.of("/monsters/灰狼/drops/魔兽皮", "/monsters/通灵猿/drops/悟道果",
                "/monsters/噬铁兽/minStageIndex", "/monsters/噬铁兽/periodMs", "/enhancements/4/bonusPpm",
                "/items/悟道果/durationMs", "/methodXpPerMinutePpm")) {
            var bad = valid.deepCopy();
            ((ObjectNode) bad.at(path.substring(0,path.lastIndexOf('/')))).remove(path.substring(path.lastIndexOf('/') + 1));
            assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(bad), path);
        }
        ((com.fasterxml.jackson.databind.node.ArrayNode) valid.path("artXp")).remove(8);
        assertThrows(IllegalStateException.class, () -> GameConfigValidator.check(valid));
    }

    @Test
    void releaseBoundaryAndLookupIsolation() throws IOException {
        copy("test-v1", 0);
        copy("next", 45_000);
        modify("next", "gathering.json", n -> object(n, "/gathering/凝血草").put("periodMs", 20_000));
        var config = GameConfig.forTests(directory);
        assertEquals(45_000L, config.nextAfter(44_999));
        assertNull(config.nextAfter(45_000));
        assertEquals(30_000, config.at(44_999).at("/gathering/凝血草/periodMs").asInt());
        assertEquals(20_000, config.at(45_000).at("/gathering/凝血草/periodMs").asInt());
        ((ObjectNode) config.releases().firstEntry().getValue()).removeAll();
        assertEquals("test-v1", config.version("test-v1").path("version").asText());
        assertEquals(503, assertThrows(ApiException.class, () -> config.at(-1)).status());
        assertEquals("CONFIG_UNAVAILABLE", assertThrows(ApiException.class, () -> config.version("missing")).code());
    }

    @Test
    void duplicateTimesAndVersionMismatchRejected() throws IOException {
        copy("test-v1", 0);
        copy("next", 0);
        invalid("重复生效时间");
        modifyManifest("next", n -> n.put("version", "test-v1"));
        invalid("目录与版本");
    }

    @Test
    void rejectsChangedBytesEvenWhenJsonMeaningDidNotChange() throws IOException {
        copy("test-v1", 0);
        Path path = directory.resolve("test-v1/recipes.json");
        Files.writeString(path, Files.readString(path) + "\n");
        invalid("摘要不匹配");
    }

    @Test
    void authenticatedFileStillNeedsSemanticValidation() throws IOException {
        copy("test-v1", 0);
        modify("test-v1", "recipes.json", n -> object(n, "/recipes/铁剑").put("periodMs", 0));
        invalid("periodMs");
        modify("test-v1", "recipes.json", n -> {
            object(n, "/recipes/铁剑").put("periodMs", 60_000);
            object(n, "/recipes/铁剑/inputs").put("未知材料", 1);
        });
        invalid("原料引用");
        modify("test-v1", "recipes.json", n -> object(n, "/recipes/铁剑/inputs").removeAll().put("铁剑", 1));
        invalid("不可达");
    }

    @Test
    void invalidProbabilityAndInitialEquipmentRejected() throws IOException {
        copy("test-v1", 0);
        modify("test-v1", "equipment.json", n -> object(n, "/qualities/0").put("probabilityPpm", 0));
        invalid("品质概率之和");
        modify("test-v1", "equipment.json", n -> object(n, "/qualities/0").put("probabilityPpm", 650_000));
        modify("test-v1", "gathering.json", n -> object(n, "/gathering/凝血草").put("extraPpm", 1_000_001));
        invalid("extraPpm");
        modify("test-v1", "character.json", n -> object(n, "/base/tools").put("采药", "二阶药锄"));
        invalid("初始工具");
    }

    @Test
    void testConfigurationCannotBeUsedOutsideTestEnvironments() throws IOException {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class,
                () -> new GameConfig(ROOT.toString(), environment, Clock.systemUTC(), null, null));
        copy("test-v1", 0);
        modifyManifest("test-v1", n -> n.put("profile", "prod"));
        invalid("测试用途");
    }

    @Test
    void laterStartCannotRewriteHistoryOrLoseFiles() throws IOException {
        var history = new MemoryHistory();
        copy("test-v1", 0);
        var original = GameConfig.forTests(directory);
        original.register(history);
        original.register(history);
        assertEquals(1, history.entries().size());
        copy("next", 1000);
        GameConfig.forTests(directory).register(history);
        assertEquals(2, history.entries().size());
        assertThrows(IllegalStateException.class, () -> original.register(history));
        modify("next", "gathering.json", n -> object(n, "/gathering/凝血草").put("periodMs", 20_000));
        assertThrows(IllegalStateException.class, () -> GameConfig.forTests(directory).register(history));
    }

    private static class MemoryHistory implements ConfigReleaseMapper {
        private final List<Entry> rows = new ArrayList<>();
        public List<Entry> entries() { return List.copyOf(rows); }
        public void register(String version, Instant time, byte[] digest) {
            rows.add(new Entry(version, "test", time.toEpochMilli(), digest));
        }
    }

    @Test void validateMethodReferencesAndPassives() throws IOException {
        var target = Files.createDirectory(directory.resolve("test-v2"));
        try (var files = Files.list(ROOT.resolve("test-v2"))) {
            for (var file : files.toList()) Files.copy(file, target.resolve(file.getFileName()));
        }
        modify("test-v2", "arts.json", root -> object(root,"/arts/烈焰诀").put("prerequisite","烈焰诀"));
        invalid("前置功法");
        modify("test-v2", "arts.json", root -> {
            object(root,"/arts/烈焰诀").put("prerequisite","赤炎诀");
            object(root,"/arts/御风诀/passive").put("followChancePpm",1_000_001);
        });
        invalid("followChancePpm");
    }

    @Test void validateGrowthBoundaries() throws IOException {
        var target = Files.createDirectory(directory.resolve("test-v4"));
        try (var files = Files.list(ROOT.resolve("test-v4"))) {
            for (var file : files.toList()) Files.copy(file, target.resolve(file.getFileName()));
        }
        modify("test-v4", "growth.json", root -> object(root,"/growth/steps/1").put("atPct",0));
        invalid("atPct");
        modify("test-v4", "growth.json", root -> {
            object(root,"/growth/steps/1").put("atPct",20);
            object(root,"/growth/toxicity/2").put("factorPpm",0);
        });
        invalid("factorPpm");
    }

    @Test void validateHuntDurationAndPassives() throws IOException {
        var target = Files.createDirectory(directory.resolve("test-v3"));
        try (var files = Files.list(ROOT.resolve("test-v3"))) {
            for (var file : files.toList()) Files.copy(file, target.resolve(file.getFileName()));
        }
        modify("test-v3", "combat.json", root -> object(root,"/monsters/灰狼").put("minPeriodMs", 20001));
        invalid("minPeriodMs");
        modify("test-v3", "combat.json", root -> object(root,"/monsters/灰狼").put("minPeriodMs", 5000));
        modify("test-v3", "arts.json", root -> object(root,"/arts/御风诀/passive").put("extraHidePpm", 1000001));
        invalid("extraHidePpm");
    }

    @Test void forgeRejectsProfitablePromotionAndInvalidLevel() throws IOException {
        var target = Files.createDirectory(directory.resolve("test-v5"));
        try (var files = Files.list(ROOT.resolve("test-v5"))) {
            for (var f : files.toList()) Files.copy(f, target.resolve(f.getFileName()));
        }
        modify("test-v5", "equipment.json", root -> object(root, "/qualities/3").put("promoteCost", 70));
        invalid("升品与分解差额");
        modify("test-v5", "equipment.json", root -> {
            object(root, "/qualities/3").put("promoteCost", 108);
            object(root, "/enhancements/2").put("forgeLevel", 3);
        });
        invalid("forgeLevel");
    }

    @Test void masterRequiresSelfSufficientMaterialsAndAnObtainableAuxiliaryPill() throws IOException {
        var target = Files.createDirectory(directory.resolve("test-v6"));
        try (var files = Files.list(ROOT.resolve("test-v6"))) {
            for (var f : files.toList()) Files.copy(f, target.resolve(f.getFileName()));
        }
        modify("test-v6", "stages.json", root -> object(root, "/breakthrough/斗师/inputs").remove("铁锭"));
        invalid("斗师材料不可达");
        modify("test-v6", "stages.json", root -> object(root, "/breakthrough/斗师/inputs").put("铁锭", 10));
        modify("test-v6", "combat.json", root -> object(root, "/monsters/灰狼/drops").put("一阶魔核", 0));
        invalid("筑基丹魔核不可达");
    }

    @Test void insightsAndInheritanceAreValidatedAtLoadTime() throws IOException {
        var target = Files.createDirectory(directory.resolve("test-v7"));
        try (var files = Files.list(ROOT.resolve("test-v7"))) {
            for (var f : files.toList()) Files.copy(f, target.resolve(f.getFileName()));
        }
        modify("test-v7", "arts.json", root -> object(root, "/arts/赤炎诀/insight").put("stat", "maxQi"));
        invalid("感悟属性");
        modify("test-v7", "arts.json", root -> {
            object(root, "/arts/赤炎诀/insight").put("stat", "attack");
            object(root, "/inheritance/1").put("ratioPpm", 50000);
        });
        invalid("ratioPpm");
        modify("test-v7", "arts.json", root -> {
            object(root, "/inheritance/1").put("ratioPpm", 100000);
            object(root, "/arts/烈焰诀").put("prerequisite", "铁壁诀");
        });
        invalid("跨流派前置");
    }

    private void invalid(String message) {
        var exception = assertThrows(IllegalStateException.class, () -> GameConfig.forTests(directory));
        assertTrue(exception.getMessage().contains(message), exception::getMessage);
    }

    private void copy(String version, long timeMs) throws IOException {
        Path target = Files.createDirectory(directory.resolve(version));
        try (var files = Files.list(ROOT.resolve("test-v1"))) {
            for (Path original : files.toList()) Files.copy(original, target.resolve(original.getFileName()));
        }
        modifyManifest(version, n -> n.put("version", version).put("effectiveAt", Instant.ofEpochMilli(timeMs).toString()));
    }

    private ObjectNode object(ObjectNode root, String path) {
        return (ObjectNode) root.at(path);
    }

    private void modifyManifest(String version, Consumer<ObjectNode> change) throws IOException {
        Path file = directory.resolve(version).resolve("manifest.json");
        var manifest = (ObjectNode) JSON.readTree(file.toFile());
        change.accept(manifest);
        JSON.writeValue(file.toFile(), manifest);
    }

    private void modify(String version, String filename, Consumer<ObjectNode> change) throws IOException {
        Path file = directory.resolve(version).resolve(filename);
        var node = (ObjectNode) JSON.readTree(file.toFile());
        change.accept(node);
        JSON.writeValue(file.toFile(), node);
        var hash = HexFormat.of().formatHex(GameConfigFiles.digest(Files.readAllBytes(file)));
        modifyManifest(version, manifest -> {
            for (var entry : manifest.path("files")) {
                if (filename.equals(entry.path("path").asText())) {
                    ((ObjectNode) entry).put("sha256", hash);
                }
            }
        });
    }
}
