package com.agentinvest.user;

import cn.dev33.satoken.secure.BCrypt;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.common.util.StpUtils;
import com.agentinvest.user.entity.User;
import com.agentinvest.user.mapper.UserMapper;
import com.agentinvest.watchlist.WatchlistDomainService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 用户服务
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService extends ServiceImpl<UserMapper, User> {
    private final WatchlistDomainService watchlistService;
    private final LoginAttemptLimiter loginAttempts;

    /**
     * 用户注册
     */
    @Transactional(rollbackFor = Exception.class)
    public User register(String username, String password, String email) {
        // 检查用户名是否存在
        if (existsByUsername(username)) {
            throw new BusinessException(ResultCode.USER_ALREADY_EXISTS);
        }

        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(BCrypt.hashpw(password));
        user.setEmail(email);
        user.setRole("USER");
        user.setStatus("ACTIVE");

        save(user);
        watchlistService.initializeDefaultWatchlist(user.getId());
        log.info("user_register_success username={}", username);

        return user;
    }

    /**
     * 用户登录
     */
    public User login(String username, String password) {
        loginAttempts.check(username);
        User user = getByUsername(username);
        if (user == null || AdminPasswordBootstrap.PENDING.equals(user.getPasswordHash())) {
            throw new BusinessException(ResultCode.PASSWORD_ERROR, "用户名或密码错误");
        }

        if (!BCrypt.checkpw(password, user.getPasswordHash())) {
            throw new BusinessException(ResultCode.PASSWORD_ERROR, "用户名或密码错误");
        }

        if (!"ACTIVE".equals(user.getStatus())) {
            throw new BusinessException("账户已被禁用");
        }

        watchlistService.initializeDefaultWatchlist(user.getId());

        loginAttempts.clear(username);

        // 登录
        StpUtils.login(user.getId());
        StpUtils.getSession().set("username", user.getUsername());
        StpUtils.getSession().set("role", user.getRole());

        log.info("user_login_success username={}", username);
        return user;
    }

    /**
     * 用户登出
     */
    public void logout() {
        StpUtils.logout();
    }

    /**
     * 获取当前用户
     */
    public User getCurrentUser() {
        Long userId = StpUtils.getUserId();
        return getById(userId);
    }

    /**
     * 根据用户名获取用户
     */
    public User getByUsername(String username) {
        return getOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username));
    }

    /**
     * 检查用户名是否存在
     */
    public boolean existsByUsername(String username) {
        return count(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username)) > 0;
    }
}
