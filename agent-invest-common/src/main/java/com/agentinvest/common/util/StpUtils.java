package com.agentinvest.common.util;

import cn.dev33.satoken.stp.StpUtil;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.ResultCode;

/**
 * 用户上下文工具类
 */
public class StpUtils {

    private StpUtils() {}

    /**
     * 获取当前登录用户ID
     */
    public static Long getUserId() {
        return StpUtil.getLoginIdAsLong();
    }

    /**
     * 获取当前登录用户名
     */
    public static String getUsername() {
        return (String) StpUtil.getSession().get("username");
    }

    /**
     * 判断是否已登录
     */
    public static boolean isLogin() {
        return StpUtil.isLogin();
    }

    /**
     * 要求当前用户已登录，未登录则抛出异常
     */
    public static void requireLogin() {
        StpUtil.checkLogin();
    }

    /**
     * 判断是否是管理员
     */
    public static boolean isAdmin() {
        return StpUtil.hasRole("ADMIN");
    }

    /**
     * 要求当前用户为管理员
     */
    public static void requireAdmin() {
        if (!isAdmin()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "需要管理员权限");
        }
    }

    /**
     * 登录
     */
    public static void login(Long userId) {
        StpUtil.login(userId);
    }

    /**
     * 登出
     */
    public static void logout() {
        StpUtil.logout();
    }

    /**
     * 获取 Token
     */
    public static String getToken() {
        return StpUtil.getTokenValue();
    }

    /**
     * 获取 Session
     */
    public static cn.dev33.satoken.session.SaSession getSession() {
        return StpUtil.getSession();
    }
}
