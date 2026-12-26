package com.agentinvest.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.result.Result;
import com.agentinvest.common.result.ResultCode;
import com.agentinvest.form.user.LoginForm;
import com.agentinvest.form.user.RegisterForm;
import com.agentinvest.vo.user.LoginResponse;
import com.agentinvest.vo.user.UserVO;
import com.agentinvest.user.UserService;
import com.agentinvest.user.entity.User;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * 用户认证控制器
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /**
     * 用户登录
     */
    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginForm form) {
        User user = userService.login(form.getUsername(), form.getPassword());

        String token = StpUtil.getTokenValue();

        return Result.success(new LoginResponse(
                user.getId(),
                user.getUsername(),
                user.getNickname(),
                user.getRole(),
                token
        ));
    }

    /**
     * 用户注册
     */
    @PostMapping("/register")
    public Result<UserVO> register(@Valid @RequestBody RegisterForm form) {
        User user = userService.register(
                form.getUsername(),
                form.getPassword(),
                form.getEmail()
        );
        return Result.success(toUserVO(user));
    }

    /**
     * 用户登出
     */
    @PostMapping("/logout")
    public Result<Void> logout() {
        userService.logout();
        return Result.success();
    }

    /**
     * 获取当前用户信息
     */
    @GetMapping("/me")
    public Result<UserVO> getCurrentUser() {
        User user = userService.getCurrentUser();
        if (user == null) {
            throw new BusinessException(ResultCode.USER_NOT_FOUND, "用户不存在");
        }
        return Result.success(toUserVO(user));
    }

    private UserVO toUserVO(User user) {
        User source = Objects.requireNonNull(user, "user must not be null");
        return UserVO.builder()
                .id(source.getId())
                .username(source.getUsername())
                .email(source.getEmail())
                .nickname(source.getNickname())
                .avatar(source.getAvatar())
                .role(source.getRole())
                .status(source.getStatus())
                .createdAt(source.getCreatedAt())
                .updatedAt(source.getUpdatedAt())
                .build();
    }
}
