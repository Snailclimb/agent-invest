package com.agentinvest.config;

import cn.dev33.satoken.exception.NotLoginException;
import com.agentinvest.common.exception.BusinessException;
import com.agentinvest.common.util.StpUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Actuator 有独立 HandlerMapping，必须在 Servlet 过滤器层保护，不能依赖 MVC 拦截器。 */
@Component
public class ActuatorAccessFilter extends OncePerRequestFilter {
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        return !(path.equals("/actuator") || path.startsWith("/actuator/"))
                || path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                             FilterChain chain) throws ServletException, IOException {
        try {
            StpUtils.requireLogin();
            StpUtils.requireAdmin();
        } catch (NotLoginException ex) {
            deny(response, 401, "请先登录");
            return;
        } catch (BusinessException ex) {
            deny(response, 403, "需要管理员权限");
            return;
        }
        chain.doFilter(request, response);
    }
    private void deny(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":" + status + ",\"message\":\"" + message + "\"}");
    }
}
