package com.agentinvest.config;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.dao.SaTokenDao;
import cn.dev33.satoken.stp.StpLogic;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;

class AuthSessionVersionConfigTest {
    @Test
    void isolatesLegacySessionAndTokenMappingsWithoutChangingHeaderName() {
        SaTokenDao original = SaManager.getSaTokenDao();
        SaTokenDao dao = mock(SaTokenDao.class);
        try {
            SaManager.setSaTokenDao(dao);
            StpLogic legacy = new StpLogic("login");
            StpLogic current = new AuthSessionVersionConfig().stpLogic();
            when(dao.getSession(legacy.splicingKeySession(42L)))
                    .thenThrow(new IllegalArgumentException("legacy session cannot be deserialized"));
            assertThat(current.getSessionByLoginId(42L)).isNotNull();
            verify(dao, never()).getSession(legacy.splicingKeySession(42L));
            verify(dao).setSession(any(), anyLong());
            assertThat(current.splicingKeyTokenValue("old-token")).isNotEqualTo(legacy.splicingKeyTokenValue("old-token"));
            assertThat(current.getTokenName()).isEqualTo(legacy.getTokenName());
            assertThat(current.getLoginIdByToken("old-token")).isNull();
        } finally {
            SaManager.setSaTokenDao(original);
        }
    }
    @Test
    void newDomainLoginAndLogoutInvalidateTokenWhileLeavingLegacyDataUntouched() {
        SaTokenDao original = SaManager.getSaTokenDao();
        var dao = new cn.dev33.satoken.dao.SaTokenDaoDefaultImpl();
        try {
            SaManager.setSaTokenDao(dao);
            StpLogic legacy = new StpLogic("login");
            StpLogic current = new AuthSessionVersionConfig().stpLogic();
            String legacyKey = legacy.splicingKeySession(42L);
            dao.setObject(legacyKey, "incompatible legacy serialized session", 600);
            String token = current.createLoginSession(42L);
            assertThat(current.getLoginIdByToken(token).toString()).isEqualTo("42");
            assertThat(legacy.getLoginIdByToken(token)).isNull();
            current.logoutByTokenValue(token);
            assertThat(current.getLoginIdByToken(token)).isNull();
            assertThat(dao.getObject(legacyKey)).isEqualTo("incompatible legacy serialized session");
        } finally {
            SaManager.setSaTokenDao(original);
            dao.destroy();
        }
    }
}
