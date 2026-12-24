package com.rogerproject.fishminer.settlement.persistence;

import com.rogerproject.fishminer.settlement.domain.GameState;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Mapper
public interface GameMapper {
    String lock(@Param("playerId") UUID playerId);
    List<String> toolHistory(@Param("s") GameState state);
    String load(@Param("playerId") UUID playerId);
    int insertCharacter(@Param("s") GameState state);
    int updateCharacter(@Param("s") GameState state);
    void saveStats(@Param("s") GameState state, @Param("talents") String talents);
    void saveActivity(@Param("s") GameState state, @Param("payload") String payload);
    void removeOldStacks(@Param("s") GameState state, @Param("items") String items);
    int saveStacks(@Param("s") GameState state, @Param("items") String items);
    void clearPreviousMethod(@Param("s") GameState state);
    void saveProgress(@Param("s") GameState state, @Param("skills") String skills,
                      @Param("mastery") String mastery, @Param("arts") String arts,
                      @Param("recipes") String recipes, @Param("gathering") String gathering);
    void saveCombat(@Param("s") GameState state);
    void saveAttempt(@Param("s") GameState state, @Param("a") GameState.Attempt attempt,
                     @Param("result") String result);
    void saveRun(@Param("s") GameState state, @Param("r") GameState.Segment segment,
                 @Param("gains") String gains);
    void appendSegments(@Param("s") GameState state, @Param("rows") String rows);
    List<String> segments(@Param("s") GameState state, @Param("scope") String scope,
                          @Param("day") LocalDate day);
    String operation(@Param("s") GameState state, @Param("key") UUID key);
    int recordOperation(@Param("s") GameState state, @Param("key") UUID key, @Param("action") String action,
                        @Param("hash") byte[] hash, @Param("status") int status, @Param("result") String result);
}
