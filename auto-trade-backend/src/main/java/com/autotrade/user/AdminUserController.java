package com.autotrade.user;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 使用者清單（唯讀，只有管理員可以呼叫，規則寫在 SecurityConfig）。
 * 管理員只由 app.auth.admin-emails 名單決定，網頁上不能新增或調整管理員。
 */
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    private final UserService userService;

    public AdminUserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public List<UserResponse> list() {
        return userService.listAll().stream().map(userService::toResponse).toList();
    }
}
