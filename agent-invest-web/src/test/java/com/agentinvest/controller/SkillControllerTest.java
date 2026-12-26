package com.agentinvest.controller;

import com.agentinvest.common.result.Result;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.skill.SkillDomainService;
import com.agentinvest.skill.SkillDomainService.SkillListItem;
import com.agentinvest.skill.entity.SkillEntity;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SkillControllerTest {

    private static final LocalDateTime UPDATED_AT = LocalDateTime.of(2026, 12, 1, 10, 0);

    private final SkillDomainService skillService = mock(SkillDomainService.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SkillController(skillService)).build();

    private static SkillListItem personal(long id, String name) {
        return new SkillListItem(id, name, name + " 的说明", List.of("personal"), false, false,
                2, UPDATED_AT, List.of("RESEARCHER"));
    }

    private static SkillListItem system(long id, String name, boolean installed) {
        return new SkillListItem(id, name, name + " 的说明", List.of("system"), true, installed,
                3, UPDATED_AT, List.of("RESEARCHER"));
    }

    @Test
    void listReturnsVisibleSkillsAndMarksInstalledOnSystemItemsOnly() throws Exception {
        when(skillService.listVisibleSkills(42L)).thenReturn(List.of(
                system(1L, "value_investing", true),
                personal(101L, "my_value_method"),
                system(2L, "trend_following", false)));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            mockMvc.perform(get("/api/skill/list"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data", hasSize(3)))
                    .andExpect(jsonPath("$.data[*].id").value(contains(1, 101, 2)))
                    .andExpect(jsonPath("$.data[0].name").value("value_investing"))
                    .andExpect(jsonPath("$.data[0].description").value("value_investing 的说明"))
                    .andExpect(jsonPath("$.data[0].system").value(true))
                    .andExpect(jsonPath("$.data[0].installed").value(true))
                    .andExpect(jsonPath("$.data[0].installable").value(false))
                    .andExpect(jsonPath("$.data[0].tags").value(contains("system")))
                    .andExpect(jsonPath("$.data[0].applicableRoles").value(contains("RESEARCHER")))
                    .andExpect(jsonPath("$.data[0].version").value(3))
                    .andExpect(jsonPath("$.data[0].updatedAt").exists())
                    .andExpect(jsonPath("$.data[1].id").value(101))
                    .andExpect(jsonPath("$.data[1].system").value(false))
                    .andExpect(jsonPath("$.data[1].installed").value(false))
                    .andExpect(jsonPath("$.data[1].installable").value(false))
                    .andExpect(jsonPath("$.data[2].id").value(2))
                    .andExpect(jsonPath("$.data[2].system").value(true))
                    .andExpect(jsonPath("$.data[2].installed").value(false))
                    .andExpect(jsonPath("$.data[0].userId").doesNotExist())
                    .andExpect(jsonPath("$.data[0].sourceSkillId").doesNotExist());
        }

        verify(skillService).listVisibleSkills(42L);
        verifyNoMoreInteractions(skillService);
    }

    @Test
    void systemListReturnsOnlySystemSkillsWithInstalledState() throws Exception {
        when(skillService.listVisibleSkills(7L)).thenReturn(List.of(
                system(1L, "value_investing", true),
                personal(101L, "my_value_method"),
                system(2L, "trend_following", false)));

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(7L);
            mockMvc.perform(get("/api/skill/system/list"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data", hasSize(2)))
                    .andExpect(jsonPath("$.data[*].id").value(contains(1, 2)))
                    .andExpect(jsonPath("$.data[*].system").value(contains(true, true)))
                    .andExpect(jsonPath("$.data[*].installed").value(contains(true, false)))
                    .andExpect(jsonPath("$.data[*].installable").value(contains(false, false)));
        }

        verify(skillService).listVisibleSkills(7L);
        verifyNoMoreInteractions(skillService);
    }

    @Test
    void entityBasedEndpointStillConvertsEntityWithoutInstalledFlag() {
        SkillEntity installed = SkillEntity.builder()
                .id(101L).userId(42L).sourceSkillId(1L).name("value_investing_my")
                .description("value_investing_my 的说明")
                .tags(new ArrayList<>(List.of("value"))).applicableRoles(List.of("RESEARCHER"))
                .version(1).updatedAt(UPDATED_AT).build();
        when(skillService.installSystemSkill(1L, 42L)).thenReturn(installed);

        try (var stp = mockStatic(StpUtils.class)) {
            stp.when(StpUtils::getUserId).thenReturn(42L);
            Result<SkillController.SkillVO> result = new SkillController(skillService).installSystemSkill(1L);
            SkillController.SkillVO vo = result.getData();
            assertEquals(Long.valueOf(101L), vo.getId());
            assertEquals("value_investing_my", vo.getName());
            assertEquals("value_investing_my 的说明", vo.getDescription());
            assertEquals(List.of("value"), vo.getTags());
            assertEquals(List.of("RESEARCHER"), vo.getApplicableRoles());
            assertEquals(Integer.valueOf(1), vo.getVersion());
            assertEquals(UPDATED_AT, vo.getUpdatedAt());
            assertFalse(vo.isSystem());
            assertFalse(vo.isInstalled());
            assertFalse(vo.isInstallable());
            assertThrows(UnsupportedOperationException.class, () -> vo.getTags().add("injected"));
        }

        verify(skillService).installSystemSkill(1L, 42L);
    }
}
