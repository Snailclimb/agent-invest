package com.agentinvest.skill;

import com.agentinvest.skill.SkillDomainService.SkillListItem;
import com.agentinvest.skill.entity.SkillEntity;
import com.agentinvest.skill.mapper.SessionSkillSnapshotMapper;
import com.agentinvest.skill.mapper.SessionSkillUsageAuditMapper;
import com.agentinvest.skill.mapper.SkillHistoryMapper;
import com.agentinvest.skill.mapper.SkillMapper;
import com.agentinvest.skill.mapper.StrategySkillMapper;
import com.agentinvest.strategy.StrategyDomainService;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;

class SkillServiceTest {

    @Test
    void strategySkillReadChecksOwnershipBeforeReadingBindings() {
        StrategyDomainService strategies = mock(StrategyDomainService.class);
        StrategySkillMapper bindings = mock(StrategySkillMapper.class);
        SkillService service = new SkillService(mock(SkillHistoryMapper.class), bindings,
                mock(SessionSkillSnapshotMapper.class), mock(SessionSkillUsageAuditMapper.class), strategies);
        when(strategies.getUserStrategyById(9L)).thenThrow(
                new com.agentinvest.common.exception.BusinessException("策略不存在或无权限"));
        assertThrows(com.agentinvest.common.exception.BusinessException.class,
                () -> service.getSkillIdsByStrategyId(9L));
        org.mockito.Mockito.verifyNoInteractions(bindings);
    }

    @Test
    void ownedStrategySkillReadReturnsBindingsAfterAuthorization() {
        StrategyDomainService strategies = mock(StrategyDomainService.class);
        StrategySkillMapper bindings = mock(StrategySkillMapper.class);
        SkillService service = new SkillService(mock(SkillHistoryMapper.class), bindings,
                mock(SessionSkillSnapshotMapper.class), mock(SessionSkillUsageAuditMapper.class), strategies);
        when(bindings.selectSkillIdsByStrategyId(9L)).thenReturn(List.of(1L, 2L));
        assertEquals(List.of(1L, 2L), service.getSkillIdsByStrategyId(9L));
        var order = org.mockito.Mockito.inOrder(strategies, bindings);
        order.verify(strategies).getUserStrategyById(9L);
        order.verify(bindings).selectSkillIdsByStrategyId(9L);
    }

    @Test
    void installSystemSkill_scopesNameUniquenessToUserAndTracksSource() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SkillEntity.class);
        SkillMapper skillMapper = mock(SkillMapper.class);
        SkillService service = new SkillService(
                mock(SkillHistoryMapper.class),
                mock(StrategySkillMapper.class),
                mock(SessionSkillSnapshotMapper.class),
                mock(SessionSkillUsageAuditMapper.class),
                mock(StrategyDomainService.class));
        ReflectionTestUtils.setField(service, "baseMapper", skillMapper);
        SkillEntity systemSkill = SkillEntity.builder()
                .id(10L)
                .name("fundamental_analysis")
                .description("description")
                .skillContent("content")
                .tags(List.of("fundamental"))
                .applicableRoles(List.of("RESEARCHER"))
                .version(3)
                .isActive(true)
                .build();
        when(skillMapper.selectById(10L)).thenReturn(systemSkill);
        when(skillMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(skillMapper.insert(any(SkillEntity.class))).thenReturn(1);

        SkillEntity installed = service.installSystemSkill(10L, 7L);

        assertEquals("fundamental_analysis_my", installed.getName());
        assertEquals(7L, installed.getUserId());
        assertEquals(10L, installed.getSourceSkillId());
        ArgumentCaptor<Wrapper<SkillEntity>> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(skillMapper, times(2)).selectCount(wrapperCaptor.capture());
        assertTrue(wrapperCaptor.getAllValues().stream()
                .allMatch(wrapper -> wrapper.getSqlSegment().contains("user_id")));
        assertTrue(wrapperCaptor.getAllValues().stream()
                .anyMatch(wrapper -> wrapper.getSqlSegment().contains("source_skill_id")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findRelatedSkillIds_usesSourceLineageWithoutCrossingUserBoundary() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SkillEntity.class);
        SkillMapper skillMapper = mock(SkillMapper.class);
        SkillService service = new SkillService(
                mock(SkillHistoryMapper.class),
                mock(StrategySkillMapper.class),
                mock(SessionSkillSnapshotMapper.class),
                mock(SessionSkillUsageAuditMapper.class),
                mock(StrategyDomainService.class));
        ReflectionTestUtils.setField(service, "baseMapper", skillMapper);
        SkillEntity installed = SkillEntity.builder()
                .id(11L)
                .userId(7L)
                .sourceSkillId(1L)
                .name("my_custom_value_skill")
                .isActive(true)
                .build();
        when(skillMapper.selectList(any(Wrapper.class))).thenReturn(List.of(
                SkillEntity.builder().id(1L).name("system_value_skill").isActive(true).build(),
                installed));

        List<Long> related = ReflectionTestUtils.invokeMethod(
                service, "findRelatedSkillIds", installed, 7L);

        assertEquals(List.of(11L, 1L), related);
        ArgumentCaptor<Wrapper<SkillEntity>> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(skillMapper).selectList(wrapperCaptor.capture());
        String sql = wrapperCaptor.getValue().getSqlSegment();
        assertTrue(sql.contains("source_skill_id"));
        assertTrue(sql.contains("user_id"));
    }

    @Test
    void installSystemSkill_rejectsSecondInstallBySourceEvenWhenCopyWasRenamed() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SkillEntity.class);
        SkillMapper skillMapper = mock(SkillMapper.class);
        SkillService service = new SkillService(
                mock(SkillHistoryMapper.class), mock(StrategySkillMapper.class),
                mock(SessionSkillSnapshotMapper.class), mock(SessionSkillUsageAuditMapper.class),
                mock(StrategyDomainService.class));
        ReflectionTestUtils.setField(service, "baseMapper", skillMapper);
        when(skillMapper.selectById(10L)).thenReturn(SkillEntity.builder()
                .id(10L).name("fundamental_analysis").isActive(true).build());
        when(skillMapper.selectCount(any(Wrapper.class))).thenReturn(1L);

        assertThrows(RuntimeException.class, () -> service.installSystemSkill(10L, 7L));

        ArgumentCaptor<Wrapper<SkillEntity>> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(skillMapper).selectCount(wrapperCaptor.capture());
        assertTrue(wrapperCaptor.getValue().getSqlSegment().contains("source_skill_id"));
    }

    @Test
    void mapToUserSkillIds_usesSourceLineageAfterInstalledCopyWasRenamed() {
        SkillEntity system = SkillEntity.builder().id(10L).name("fundamental_analysis").build();
        SkillEntity renamedCopy = SkillEntity.builder()
                .id(11L).userId(7L).sourceSkillId(10L).name("my_value_method").build();
        SkillService service = new SkillService(
                mock(SkillHistoryMapper.class), mock(StrategySkillMapper.class),
                mock(SessionSkillSnapshotMapper.class), mock(SessionSkillUsageAuditMapper.class),
                mock(StrategyDomainService.class)) {
            @Override
            public List<SkillEntity> listByIds(Collection<? extends Serializable> idList) {
                return List.of(system);
            }

            @Override
            public List<SkillEntity> list(Wrapper<SkillEntity> queryWrapper) {
                return List.of(renamedCopy);
            }
        };

        assertEquals(List.of(11L), service.mapToUserSkillIds(List.of(10L), 7L));
    }

    // ==================== 技能列表 ====================

    private static final LocalDateTime UPDATED_AT = LocalDateTime.of(2026, 12, 1, 10, 0);

    @SuppressWarnings("unchecked")
    private static SkillMapper skillMapperReturning(List<SkillEntity> rows) {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                SkillEntity.class);
        SkillMapper skillMapper = mock(SkillMapper.class);
        when(skillMapper.selectList(any(Wrapper.class))).thenReturn(rows);
        return skillMapper;
    }

    private static SkillService serviceWithMapper(SkillMapper skillMapper) {
        SkillService service = new SkillService(
                mock(SkillHistoryMapper.class), mock(StrategySkillMapper.class),
                mock(SessionSkillSnapshotMapper.class), mock(SessionSkillUsageAuditMapper.class),
                mock(StrategyDomainService.class));
        ReflectionTestUtils.setField(service, "baseMapper", skillMapper);
        return service;
    }

    private static SkillEntity personalSkill(Long id, String name, Long sourceSkillId) {
        return SkillEntity.builder()
                .id(id).userId(7L).name(name).sourceSkillId(sourceSkillId)
                .build();
    }

    private static SkillEntity systemSkill(Long id, String name) {
        return SkillEntity.builder().id(id).name(name).build();
    }

    private static List<Long> ids(List<SkillListItem> items) {
        return items.stream().map(SkillListItem::id).toList();
    }

    private static Set<Long> installedSystemIds(List<SkillListItem> items) {
        return items.stream().filter(SkillListItem::installed)
                .map(SkillListItem::id).collect(Collectors.toSet());
    }

    @SuppressWarnings("unchecked")
    private static void verifySingleListQuery(SkillMapper skillMapper) {
        verify(skillMapper, times(1)).selectList(any(Wrapper.class));
        verifyNoMoreInteractions(skillMapper);
    }

    @Test
    void listVisibleSkills_queriesOnceForVisibleActiveSkillsWithListProjection() {
        SkillMapper skillMapper = skillMapperReturning(List.of(
                systemSkill(10L, "value_investing"),
                personalSkill(11L, "my_value_method", 10L)));
        SkillService service = serviceWithMapper(skillMapper);

        List<SkillListItem> items = service.listVisibleSkills(7L);

        assertEquals(List.of(10L, 11L), ids(items));
        assertEquals(Set.of(10L), installedSystemIds(items));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<SkillEntity>> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(skillMapper, times(1)).selectList(wrapperCaptor.capture());
        verifyNoMoreInteractions(skillMapper);
        Wrapper<SkillEntity> wrapper = wrapperCaptor.getValue();
        assertEquals(Set.of("id", "user_id", "source_skill_id", "name", "description", "tags",
                        "version", "updated_at", "applicable_roles"),
                Arrays.stream(wrapper.getSqlSelect().split(","))
                        .map(String::trim).collect(Collectors.toSet()));
        String sql = wrapper.getSqlSegment().replaceAll("#\\{[^}]+}", "?").replaceAll("\\s+", " ").trim();
        assertEquals("((user_id = ? OR user_id IS NULL) AND is_active = ?) ORDER BY user_id DESC,updated_at DESC", sql);
        var query = assertInstanceOf(AbstractWrapper.class, wrapper);
        assertEquals(Set.of(7L, true), new HashSet<>(query.getParamNameValuePairs().values()));
    }

    @Test
    void listVisibleSkills_resolvesManyLegacyCopiesWithASingleQuery() {
        List<SkillEntity> rows = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            rows.add(systemSkill((long) i, "system_skill_" + i));
            rows.add(personalSkill(1000L + i, "system_skill_" + i + "_my", null));
        }
        rows.add(personalSkill(5000L, "enemy", null));
        SkillMapper skillMapper = skillMapperReturning(rows);
        SkillService service = serviceWithMapper(skillMapper);

        List<SkillListItem> items = service.listVisibleSkills(7L);

        verifySingleListQuery(skillMapper);
        assertEquals(401, items.size());
        assertEquals(200, installedSystemIds(items).size());
        assertTrue(items.stream().filter(SkillListItem::system).allMatch(SkillListItem::installed));
        assertTrue(items.stream().filter(item -> !item.system()).noneMatch(SkillListItem::installed));
    }

    @Test
    void listVisibleSkills_prefersSourceIdOverCopyName() {
        // 11 的名称像 10 的副本，来源却是 20；12 改过名（无 _my 后缀），只能靠来源识别
        SkillMapper skillMapper = skillMapperReturning(List.of(
                systemSkill(10L, "value_investing"),
                systemSkill(20L, "trend_following"),
                personalSkill(11L, "value_investing_my", 20L),
                personalSkill(12L, "my_trend_rules", 10L)));
        SkillService service = serviceWithMapper(skillMapper);

        List<SkillListItem> items = service.listVisibleSkills(7L);

        assertEquals(Set.of(10L, 20L), installedSystemIds(items));
        assertTrue(items.stream().filter(item -> !item.system()).noneMatch(SkillListItem::installed));
        verifySingleListQuery(skillMapper);
    }

    @Test
    void listVisibleSkills_doesNotFallBackToNameWhenSourceIsNoLongerVisible() {
        // 来源系统技能 99 已不可见；名称虽指向 10，也不能误标为已安装
        SkillMapper skillMapper = skillMapperReturning(List.of(
                systemSkill(10L, "value_investing"),
                personalSkill(11L, "value_investing_my", 99L)));
        SkillService service = serviceWithMapper(skillMapper);

        List<SkillListItem> items = service.listVisibleSkills(7L);

        assertTrue(installedSystemIds(items).isEmpty());
        verifySingleListQuery(skillMapper);
    }

    @Test
    void listVisibleSkills_mapsLegacyCopiesByExactSuffixAndLeavesOthersUninstalled() {
        SkillMapper skillMapper = skillMapperReturning(List.of(
                systemSkill(10L, "value_investing"),
                systemSkill(20L, "trend_following"),
                systemSkill(30L, "sector_rotation"),
                personalSkill(11L, "value_investing_my", null),  // 老副本：没有来源 ID
                personalSkill(12L, "enemy", null),                // 普通个人技能：以 my 结尾但不是 _my
                personalSkill(13L, "trend_following", null),      // 与系统技能同名，不参与名称映射
                personalSkill(14L, "trend_following_my", null)));
        SkillService service = serviceWithMapper(skillMapper);

        List<SkillListItem> items = service.listVisibleSkills(7L);

        assertEquals(Set.of(10L, 20L), installedSystemIds(items));  // 30 未安装
        assertTrue(items.stream().filter(item -> !item.system()).noneMatch(SkillListItem::installed));
        verifySingleListQuery(skillMapper);
    }

    @Test
    void listVisibleSkills_returnsEmptyListWithASingleQuery() {
        SkillMapper skillMapper = skillMapperReturning(List.of());
        SkillService service = serviceWithMapper(skillMapper);

        assertTrue(service.listVisibleSkills(7L).isEmpty());

        verifySingleListQuery(skillMapper);
    }

    @Test
    void listVisibleSkills_returnsImmutableSnapshotsIndependentOfEntities() {
        List<String> entityTags = new ArrayList<>(List.of("value", "investing"));
        SkillMapper skillMapper = skillMapperReturning(List.of(
                SkillEntity.builder()
                        .id(10L).name("value_investing").description("系统说明")
                        .tags(entityTags).applicableRoles(List.of("RESEARCHER", "STRATEGIST"))
                        .version(3).updatedAt(UPDATED_AT)
                        .build(),
                personalSkill(11L, "value_investing_my", 10L)));
        SkillService service = serviceWithMapper(skillMapper);

        List<SkillListItem> items = service.listVisibleSkills(7L);
        SkillListItem systemItem = items.get(0);
        SkillListItem personalItem = items.get(1);

        assertEquals(new SkillListItem(10L, "value_investing", "系统说明", List.of("value", "investing"),
                true, true, 3, UPDATED_AT, List.of("RESEARCHER", "STRATEGIST")), systemItem);
        assertThrows(UnsupportedOperationException.class, () -> systemItem.tags().add("injected"));
        assertThrows(UnsupportedOperationException.class, () -> systemItem.applicableRoles().add("DEBATER"));
        entityTags.add("changed_after_query");
        assertEquals(List.of("value", "investing"), systemItem.tags());
        assertNull(personalItem.tags());
        assertNull(personalItem.applicableRoles());
        assertFalse(personalItem.system());
        assertFalse(personalItem.installed());
        assertFalse(SkillListItem.from(personalSkill(12L, "my_rules", 10L), true).installed());
    }
}
