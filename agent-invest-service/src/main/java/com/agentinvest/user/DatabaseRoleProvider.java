package com.agentinvest.user;

import cn.dev33.satoken.stp.StpInterface;
import com.agentinvest.user.mapper.UserMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 每次鉴权查询当前角色，禁用或撤销管理员权限立即生效。 */
@Component
@RequiredArgsConstructor
public class DatabaseRoleProvider implements StpInterface {
    private final UserMapper users;
    @Override public List<String> getPermissionList(Object loginId, String loginType) { return List.of(); }
    @Override public List<String> getRoleList(Object loginId, String loginType) {
        var user = users.selectById(Long.valueOf(loginId.toString()));
        return user != null && "ACTIVE".equals(user.getStatus()) && user.getRole() != null
                ? List.of(user.getRole()) : List.of();
    }
}
