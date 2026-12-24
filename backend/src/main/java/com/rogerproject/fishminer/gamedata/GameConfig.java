package com.rogerproject.fishminer.gamedata;

import com.fasterxml.jackson.databind.JsonNode;
import com.rogerproject.fishminer.common.web.ApiException;
import com.rogerproject.fishminer.gamedata.GameConfigFiles.Release;
import com.rogerproject.fishminer.gamedata.persistence.ConfigReleaseMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@DependsOnDatabaseInitialization
public final class GameConfig {
    private final NavigableMap<Long, Release> timeline;
    private final Map<String, Release> versions;

    @Autowired
    public GameConfig(@Value("${GAME_CONFIG_DIR}") String root, Environment environment, Clock clock,
                      ConfigReleaseMapper mapper, PlatformTransactionManager transactions) {
        this(readTestProfile(environment, root));
        if (timeline.floorKey(clock.millis()) == null) {
            throw new IllegalStateException("当前没有生效的配置");
        }
        new TransactionTemplate(transactions).executeWithoutResult(status -> register(mapper));
    }

    private GameConfig(NavigableMap<Long, Release> releases) {
        timeline = Collections.unmodifiableNavigableMap(releases);
        versions = releases.values().stream().collect(Collectors.toUnmodifiableMap(Release::version, Function.identity()));
    }

    private static NavigableMap<Long, Release> readTestProfile(Environment environment, String root) {
        String[] active = environment.getActiveProfiles();
        if (active.length != 1 || !Set.of("dev", "test").contains(active[0]) || root.isBlank()) {
            throw new IllegalStateException("测试配置只允许在 dev 或 test 环境加载，且必须指定 GAME_CONFIG_DIR");
        }
        return GameConfigFiles.read(Path.of(root));
    }

    public static GameConfig forTests(Path root) {
        return new GameConfig(GameConfigFiles.read(root));
    }

    public static JsonNode loadTest(Path root) {
        return GameConfigFiles.loadTest(root);
    }

    // 数据库历史必须是文件历史的前缀，避免给已经结算的时间段追插新的配置。
    void register(ConfigReleaseMapper mapper) {
        List<Release> files = List.copyOf(timeline.values());
        int existing = verifyHistory(mapper.entries(), files);
        for (int i = existing; i < files.size(); i++) {
            var release = files.get(i);
            mapper.register(release.version(), Instant.ofEpochMilli(release.timeMs()), release.digest());
        }
        if (verifyHistory(mapper.entries(), files) != files.size()) {
            throw new IllegalStateException("配置版本登记不完整");
        }
    }

    private static int verifyHistory(List<ConfigReleaseMapper.Entry> history, List<Release> files) {
        for (int i = 0; i < history.size(); i++) {
            var row = history.get(i);
            if (i >= files.size() || !"test".equals(row.profile()) || !row.version().equals(files.get(i).version())
                    || row.timeMs() != files.get(i).timeMs()
                    || !MessageDigest.isEqual(row.digest(), files.get(i).digest())) {
                throw new IllegalStateException("缺少历史配置或版本已变更 " + row.version());
            }
        }
        return history.size();
    }

    public JsonNode at(long timeMs) {
        var entry = timeline.floorEntry(timeMs);
        if (entry == null) throw unavailable();
        return entry.getValue().data().deepCopy();
    }

    public boolean isTool(String version, String itemCode) {
        var release = versions.get(version);
        if (release == null) throw unavailable();
        return "工具".equals(release.data().path("items").path(itemCode).path("category").asText());
    }

    public boolean hasEstate(String version) {
        var release = versions.get(version);
        if (release == null) throw unavailable();
        return release.data().has("book");
    }

    public Set<String> gatheringCodes(String version) {
        var release = versions.get(version);
        if (release == null) throw unavailable();
        return release.data().path("gathering").properties().stream()
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
    }

    public JsonNode version(String version) {
        var release = version == null ? null : versions.get(version);
        if (release == null) throw unavailable();
        return release.data().deepCopy();
    }

    public Long nextAfter(long timeMs) {
        return timeline.higherKey(timeMs);
    }

    public NavigableMap<Long, JsonNode> releases() {
        var result = new TreeMap<Long, JsonNode>();
        timeline.forEach((time, release) -> result.put(time, release.data().deepCopy()));
        return Collections.unmodifiableNavigableMap(result);
    }

    private static ApiException unavailable() {
        return new ApiException(503, "CONFIG_UNAVAILABLE", "缺少适用的历史配置，结算已暂停");
    }
}
