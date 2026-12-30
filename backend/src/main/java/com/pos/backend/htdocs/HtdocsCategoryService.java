package com.pos.backend.htdocs;

import com.pos.backend.dto.CategoryDtos;
import com.pos.backend.exception.BusinessException;
import com.pos.backend.exception.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

@Service
@Profile("htdocs")
@RequiredArgsConstructor
public class HtdocsCategoryService {

    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<CategoryDtos.Response> list() {
        return jdbc.query(
                "SELECT category_id, category_name, sequence, active FROM category ORDER BY sequence ASC, category_name ASC",
                (rs, i) -> {
                    String name = rs.getString("category_name");
                    return new CategoryDtos.Response(
                            rs.getLong("category_id"),
                            name,
                            inferIcon(name),
                            rs.getInt("active") == 1,
                            rs.getInt("sequence")
                    );
                }
        );
    }

    @Transactional
    public CategoryDtos.Response create(CategoryDtos.Request r) {
        String name = r.name().trim();
        Integer dup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM category WHERE LOWER(category_name) = LOWER(?) AND active = 1",
                Integer.class, name);
        if (dup != null && dup > 0) {
            throw new BusinessException("มีหมวดหมู่ชื่อ \"" + name + "\" แล้ว");
        }

        int seq = r.sortOrder() != null ? r.sortOrder() : nextSequence();
        int active = (r.active() == null || r.active()) ? 1 : 0;

        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO category (category_name, sequence, active, created_at, updated_at) VALUES (?, ?, ?, NOW(), NOW())",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, name);
            ps.setInt(2, seq);
            ps.setInt(3, active);
            return ps;
        }, kh);

        Long id = kh.getKey() != null ? kh.getKey().longValue() : null;
        return new CategoryDtos.Response(id, name, blankOrInfer(r.icon(), name), active == 1, seq);
    }

    @Transactional
    public CategoryDtos.Response update(Long id, CategoryDtos.Request r) {
        ensureExists(id);
        String name = r.name().trim();
        Integer dup = jdbc.queryForObject(
                "SELECT COUNT(*) FROM category WHERE LOWER(category_name) = LOWER(?) AND category_id <> ? AND active = 1",
                Integer.class, name, id);
        if (dup != null && dup > 0) {
            throw new BusinessException("มีหมวดหมู่ชื่อ \"" + name + "\" แล้ว");
        }

        int active = (r.active() == null || r.active()) ? 1 : 0;
        int seq = r.sortOrder() != null ? r.sortOrder() : 0;
        jdbc.update(
                "UPDATE category SET category_name = ?, sequence = ?, active = ?, updated_at = NOW() WHERE category_id = ?",
                name, seq, active, id);
        return new CategoryDtos.Response(id, name, blankOrInfer(r.icon(), name), active == 1, seq);
    }

    @Transactional
    public void delete(Long id) {
        ensureExists(id);
        Integer used = jdbc.queryForObject(
                "SELECT COUNT(*) FROM product WHERE category_id = ? AND active = 1 AND product_id > 2",
                Integer.class, id);
        if (used != null && used > 0) {
            throw new BusinessException("ลบไม่ได้ เพราะยังมีสินค้าในหมวดนี้");
        }
        jdbc.update("UPDATE category SET active = 0, updated_at = NOW() WHERE category_id = ?", id);
    }

    public void ensureExists(Long id) {
        Integer cnt = jdbc.queryForObject("SELECT COUNT(*) FROM category WHERE category_id = ?", Integer.class, id);
        if (cnt == null || cnt == 0) {
            throw new NotFoundException("ไม่พบหมวดหมู่ id: " + id);
        }
    }

    private int nextSequence() {
        Integer max = jdbc.queryForObject("SELECT COALESCE(MAX(sequence), 0) FROM category", Integer.class);
        return (max != null ? max : 0) + 1;
    }

    private static String blankOrInfer(String icon, String name) {
        return (icon != null && !icon.isBlank()) ? icon.trim() : inferIcon(name);
    }

    static String inferIcon(String name) {
        if (name == null) return "apps";
        String n = name.toLowerCase();
        if (n.contains("เครื่องดื่ม") || n.contains("น้ำ") || n.contains("กาแฟ") || n.contains("ชา")) return "local_cafe";
        if (n.contains("เบเกอรี่") || n.contains("ขนมปัง")) return "bakery_dining";
        if (n.contains("ขนม")) return "cookie";
        if (n.contains("อาหาร") || n.contains("มาม่า") || n.contains("ข้าว")) return "ramen_dining";
        if (n.contains("สด") || n.contains("ไข่") || n.contains("นม")) return "egg_alt";
        if (n.contains("ส่วนตัว") || n.contains("สบู่")) return "soap";
        if (n.contains("บ้าน") || n.contains("ทำความสะอาด")) return "cleaning_services";
        return "apps";
    }
}
