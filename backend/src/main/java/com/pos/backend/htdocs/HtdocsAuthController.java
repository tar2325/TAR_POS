package com.pos.backend.htdocs;

import com.pos.backend.dto.AuthDtos;
import com.pos.backend.model.AppUser;
import com.pos.backend.model.UserRole;
import com.pos.backend.security.JwtService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@Profile("htdocs")
@RequestMapping("/auth")
@RequiredArgsConstructor
@Tag(name = "Auth (htdocs MariaDB)")
public class HtdocsAuthController {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    @PostMapping("/login")
    @Operation(summary = "Login against htdocs shop.users table")
    public AuthDtos.LoginResponse login(@Valid @RequestBody AuthDtos.LoginRequest req) {
        AppUser user = findActiveUser(req.username().trim());
        if (user == null || user.getPasswordHash() == null || user.getPasswordHash().isBlank()
                || !matchesPassword(req.password(), user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ชื่อผู้ใช้หรือรหัสผ่านไม่ถูกต้อง");
        }
        return new AuthDtos.LoginResponse(jwt.issue(user), "", AuthDtos.UserDto.from(user));
    }

    @GetMapping("/me")
    @Operation(summary = "Get current authenticated user profile from htdocs shop.users")
    public AuthDtos.UserDto me(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่ได้เข้าสู่ระบบ");
        }
        AppUser user = findActiveUser(auth.getName());
        if (user == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบข้อมูลผู้ใช้");
        }
        return AuthDtos.UserDto.from(user);
    }

    private AppUser findActiveUser(String username) {
        List<AppUser> rows = jdbc.query(
                "SELECT id, username, password, name, last_name, permission, active FROM users WHERE username = ? AND active = 1 LIMIT 1",
                (rs, i) -> {
                    String first = rs.getString("name");
                    String last = rs.getString("last_name");
                    String display = ((first != null ? first : "") + " " + (last != null ? last : "")).trim();
                    if (display.isEmpty()) display = rs.getString("username");
                    return AppUser.builder()
                            .id(rs.getLong("id"))
                            .username(rs.getString("username"))
                            .passwordHash(rs.getString("password"))
                            .displayName(display)
                            .role(mapPermission(rs.getString("permission")))
                            .active(rs.getInt("active") == 1)
                            .build();
                },
                username
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    private boolean matchesPassword(String raw, String storedHash) {
        try {
            if (encoder.matches(raw, storedHash)) {
                return true;
            }
            // Laravel bcrypt uses $2y$; normalize to $2a$ as fallback if needed
            if (storedHash.startsWith("$2y$")) {
                return encoder.matches(raw, "$2a$" + storedHash.substring(4));
            }
            return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static UserRole mapPermission(String permission) {
        if (permission == null) return UserRole.CASHIER;
        return switch (permission.trim().toLowerCase()) {
            case "owner", "admin" -> UserRole.ADMIN;
            case "manager", "test" -> UserRole.MANAGER;
            default -> UserRole.CASHIER;
        };
    }
}
