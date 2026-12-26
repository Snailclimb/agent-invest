package com.agentinvest.user;
import com.agentinvest.user.mapper.UserMapper;
import com.agentinvest.user.entity.User;
import org.junit.jupiter.api.Test;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
class DatabaseRoleProviderTest {
    @Test void roleRevocationAndDisableApplyWithoutRelogin() {
        var users = mock(UserMapper.class);
        var user = new User(); user.setRole("ADMIN"); user.setStatus("ACTIVE");
        when(users.selectById(42L)).thenReturn(user);
        var roles = new DatabaseRoleProvider(users);
        assertThat(roles.getRoleList(42L, "login")).containsExactly("ADMIN");
        user.setRole("USER");
        assertThat(roles.getRoleList(42L, "login")).containsExactly("USER");
        user.setStatus("DISABLED");
        assertThat(roles.getRoleList(42L, "login")).isEmpty();
        assertThat(roles.getRoleList(99L, "login")).isEmpty();
    }
}
