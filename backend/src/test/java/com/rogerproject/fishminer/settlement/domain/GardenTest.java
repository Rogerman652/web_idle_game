package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rogerproject.fishminer.gamedata.GameConfig;
import org.junit.jupiter.api.Test;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class GardenTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final GameConfig CONFIG = GameConfig.forTests(Path.of("../game-config"));
    private static final long CUT = CONFIG.releases().entrySet().stream()
            .filter(e -> "test-v12".equals(e.getValue().path("version").asText())).findFirst().orElseThrow().getKey();
    private static final long HALF_HOUR = 1_800_000;
    private static final Draw LOW = (seed, number, key) -> 0;
    private final GameEngine engine = new GameEngine(CONFIG.releases(), () -> 0L, 10000, LOW);
    private final GameState s = engine.newGame(CUT);
    private final Rules r = new Rules(s, CONFIG.version("test-v12"), LOW);

    @Test void tierYieldsIncludeWellBonusAndRejectMissingTier() {
        var config = CONFIG.version("test-v21").deepCopy();
        var garden = (ObjectNode) config.path("garden");
        int[] yields = {6, 8, 10, 14, 18};
        Garden.validate(config);
        s.buildings.put("聚灵井", 2);
        for (var crop : Garden.view(new Rules(s, config, LOW)).crops()) {
            int tier = config.path("items").path(crop.item()).path("tier").asInt();
            assertEquals(yields[tier - 1] + 2, crop.quantity(), crop.item());
        }
        ((ObjectNode) garden.at("/tiers/2")).remove("baseYield");
        assertThrows(IllegalStateException.class, () -> Garden.validate(config));
    }

    @Test void onlyUnlockedHerbsAndOwnedVacantFieldsAcceptPlanting() {
        assertEquals(1, Garden.view(r).fieldCount());
        assertEquals(15, Garden.view(r).crops().size());
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.plant", "1:凝血草", 1));
        s.coins = 4;
        for (var target : new String[]{"0:凝血草", "2:凝血草", "01:凝血草", "1:铁矿石", "1:赤阳花", "1:百年凝血草"}) {
            assertThrows(GameRejection.class, () -> Garden.act(r, "garden.plant", target, 1));
        }
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.plant", "1:凝血草", 2));
        assertEquals(4, s.coins);
        assertTrue(s.plots.isEmpty());
        Garden.act(r, "garden.plant", "1:凝血草", 1);
        assertEquals(0, s.coins);
        assertEquals(new Plot("凝血草", CUT, CUT + HALF_HOUR, 6), s.plots.get("1"));
    }

    @Test void lockedYieldManualHarvestAndStaleRequests() throws Exception {
        s.coins = 500;
        Garden.act(r, "garden.plant", "1:凝血草", 1);
        Garden.act(r, "garden.upgrade", "聚灵井:1", 1);
        Garden.act(r, "garden.upgrade", "灵田:1", 1);
        assertEquals(2, Garden.view(r).fieldCount());
        Garden.act(r, "garden.plant", "2:聚灵草", 1);
        assertEquals(12, s.coins);
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.plant", "1:聚灵草", 1));
        assertEquals(12, s.coins);
        var restored = JSON.readValue(JSON.writeValueAsBytes(s), GameState.class);
        assertEquals(s.plots, restored.plots);
        assertEquals(s.buildings, restored.buildings);
        assertTrue(engine.advance(s, CUT + HALF_HOUR - 1));
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.harvest", "1:" + CUT, 1));
        assertEquals(0, r.owned("凝血草"));
        assertTrue(engine.advance(s, CUT + HALF_HOUR));
        Garden.act(r, "garden.harvest", "1:" + CUT, 1);
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.harvest", "1:" + CUT, 1));
        assertEquals(6, r.owned("凝血草"));
        Garden.act(r, "garden.plant", "1:凝血草", 1);
        assertTrue(engine.advance(s, CUT + 7 * 86_400_000L));
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.harvest", "1:" + CUT, 1));
        assertEquals(0, r.owned("聚灵草"));
        Garden.act(r, "garden.harvest", "2:" + CUT, 1);
        Garden.act(r, "garden.harvest", "1:" + (CUT + HALF_HOUR), 1);
        assertEquals(13, r.owned("凝血草"));
        assertEquals(7, r.owned("聚灵草"));
        assertEquals(8, s.coins);
        assertTrue(s.plots.isEmpty());
    }

    @Test void historicalVersionAndInvalidConfigHaveNoFreeUpgrades() {
        var old = new Rules(engine.newGame(CUT - 1), CONFIG.version("test-v11"), LOW);
        assertEquals(0, Garden.cultivationPpm(old));
        assertThrows(GameRejection.class, () -> Garden.act(old, "garden.plant", "1:凝血草", 1));
        assertTrue(engine.advance(old.s, CUT));
        assertTrue(old.s.plots.isEmpty());
        assertTrue(old.s.buildings.isEmpty());
        var bad = r.c.deepCopy();
        ((ObjectNode) bad.at("/garden/tiers/1")).put("minutes", 0);
        assertThrows(IllegalStateException.class, () -> Garden.validate(bad));
        s.coins = 10000;
        Garden.act(r, "garden.upgrade", "修炼室:1", 1);
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.upgrade", "修炼室:1", 1));
        Garden.act(r, "garden.upgrade", "修炼室:2", 1);
        Garden.act(r, "garden.upgrade", "修炼室:3", 1);
        assertThrows(GameRejection.class, () -> Garden.act(r, "garden.upgrade", "修炼室:4", 1));
        assertEquals(3500, s.coins);
    }

    @Test void splitAndWholeAdvancesKeepTheSameCultivationAndHarvest() {
        var second = new Rules(engine.newGame(CUT), r.c, LOW);
        for (Rules game : new Rules[]{r, second}) {
            game.s.coins = 504;
            engine.execute(game.s, "activities/start", JSON.createObjectNode().put("type", "CULTIVATION"));
            assertTrue(engine.advance(game.s, CUT + 60_000));
            assertEquals(new Fraction(66), game.s.cultivation);
            Garden.act(game, "garden.upgrade", "修炼室:1", 1);
            assertEquals(new Fraction(336, 5), new Growth(game).rate);
            Garden.act(game, "garden.plant", "1:聚灵草", 1);
        }
        for (int i = 1; i < 30; i++) assertTrue(engine.advance(second.s, CUT + (i + 1) * 60_000L));
        for (Rules game : new Rules[]{r, second}) {
            assertTrue(engine.advance(game.s, CUT + HALF_HOUR + 60_000));
            Garden.act(game, "garden.harvest", "1:" + (CUT + 60_000), 1);
            assertEquals("CULTIVATION", game.s.activity.type);
            assertEquals(6, game.owned("聚灵草"));
            assertEquals(0, game.s.coins);
        }
        assertEquals(s.stageIndex, second.s.stageIndex);
        assertEquals(s.cultivation, second.s.cultivation);
        assertEquals(s.activity.gains, second.s.activity.gains);
    }
}
