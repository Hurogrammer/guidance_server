package esum.escm.guidance_server.menu;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.HashSet;

@Service
public class MenuRegistrationService {
    private static final String ADMIN_PREFIX = "ADMIN";
    private static final String ID_BODY_PATTERN = "[A-Za-z0-9]{2}[0-9]{6}";
    private final JdbcTemplate jdbc;
    public MenuRegistrationService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional(readOnly = true)
    public Recommendation recommend(String userType, String parentId, String title, String prefix) {
        userType = requireUserType(userType, false);
        Parent parent = parent(parentId, userType, false);
        String idPrefix = idPrefix(userType);
        int depth = parent == null ? 0 : parent.depth() + 1;
        if (depth == 0) {
            var matches = title == null || title.isBlank() ? List.<Match>of() : jdbc.query(
                    "SELECT MENU_ID, MENU_NM, USR_TPC FROM PT_MENU_AMN WHERE MENU_LVL = '0'"
                            + " AND TRIM(MENU_NM) = ? AND MENU_ID REGEXP '^(ADMIN)?[A-Za-z0-9]{2}000000$'"
                            + " ORDER BY CASE WHEN TRIM(USR_TPC) = ? THEN 0 ELSE 1 END, MENU_ID",
                    (row, index) -> new Match(row.getString("MENU_ID"), row.getString("MENU_NM"), row.getString("USR_TPC")), title.trim(), userType);
            return new Recommendation(0, null, null, userType,
                    matches.isEmpty() ? "" : idBody(matches.getFirst().menuId()).substring(0, 2), "000", "000", matches);
        }
        var existing = depth != 2 || (prefix != null && !prefix.isBlank()) ? List.<String>of()
                : jdbc.queryForList("SELECT MENU_ID FROM PT_MENU_AMN WHERE PARENT_ID = ? AND TRIM(USR_TPC) = ?"
                        + " AND MENU_LVL = '2' AND MENU_ID REGEXP ? ORDER BY MENU_ID LIMIT 1",
                        String.class, parent.id(), userType, "^" + idPrefix + ID_BODY_PATTERN + "$");
        String base = depth == 1 ? idBody(parent.id()).substring(0, 2)
                : prefix == null || prefix.isBlank() ? idBody(existing.isEmpty() ? parent.id() : existing.getFirst()).substring(0, 5) : prefix;
        if (depth == 2 && !base.matches("[A-Za-z0-9]{2}[0-9]{3}")) throw bad("Enter two letters or digits followed by three digits for the depth-2 prefix");
        String storedPrefix = idPrefix + base;
        List<String> ids = jdbc.queryForList("SELECT MENU_ID FROM PT_MENU_AMN WHERE MENU_ID LIKE ?", String.class, storedPrefix + "%");
        String free = freeSegment(ids, storedPrefix, depth);
        return new Recommendation(depth, parent.id(), parent.title(), userType, base.substring(0, 2),
                depth == 1 ? free : base.substring(2), depth == 1 ? "000" : free, List.of());
    }

    static String freeSegment(List<String> ids, String prefix, int depth) {
        Set<String> used = new HashSet<>();
        boolean admin = prefix.startsWith(ADMIN_PREFIX);
        for (String id : ids) {
            // MENU_ID uses a case-insensitive collation; case variants occupy the same prefix.
            String body = idBody(id);
            if (admin == (id.length() != body.length()) && body.matches(ID_BODY_PATTERN)
                    && id.regionMatches(true, 0, prefix, 0, prefix.length())) {
                used.add(depth == 1 ? body.substring(2, 5) : body.substring(5));
            }
        }
        for (int i = 1; i <= 999; i++) {
            String segment = String.format(java.util.Locale.ROOT, "%03d", i);
            if (!used.contains(segment)) return segment;
        }
        return "";
    }

    @Transactional(readOnly = true)
    public Availability availability(String menuId) {
        if (menuId == null || !idBody(menuId).matches(ID_BODY_PATTERN)) {
            throw bad("Menu ID must contain two letters or digits followed by six digits, with ADMIN for type 99");
        }
        return new Availability(!exists(menuId));
    }

    @Transactional
    public MenuResponse create(CreateRequest request, String admin) {
        String id = request.menuId();
        String idPrefix = idPrefix(request.userType());
        if (!validId(id, idPrefix)) {
            throw bad(idPrefix.isEmpty() ? "Menu ID must contain two letters or digits followed by six digits"
                    : "Type 99 menu IDs must start with ADMIN, followed by two letters or digits and six digits");
        }
        String body = id.substring(idPrefix.length());
        if (request.title() == null || request.title().isBlank() || request.title().trim().length() > 100) {
            throw bad("Enter a menu name of 1 to 100 characters");
        }
        // A catalog-row lock serializes registration within a user type, including top menus.
        String userType = requireUserType(request.userType(), true);
        Parent parent = parent(request.parentId(), userType, true);
        int depth = parent == null ? 0 : parent.depth() + 1;
        if (depth == 0 && !body.endsWith("000000")) throw bad("Depth-0 IDs must end in six zeroes");
        if (depth == 1 && (!body.startsWith(idBody(parent.id()).substring(0, 2)) || !body.endsWith("000") || body.substring(2, 5).equals("000"))) {
            throw bad("Depth-1 IDs must use the parent's first two characters, a number from 001 to 999, and end in 000");
        }
        if (depth == 2 && body.endsWith("000")) throw bad("The last three digits must be between 001 and 999");
        if (exists(id)) throw duplicate();
        Integer maximum = jdbc.queryForObject("SELECT COALESCE(MAX(SORT_ORDER), 0) FROM PT_MENU_AMN"
                + " WHERE NULLIF(TRIM(PARENT_ID), '') <=> ? AND TRIM(USR_TPC) = ?", Integer.class,
                parent == null ? null : parent.id(), userType);
        int order = Math.addExact(maximum == null ? 0 : maximum, 1);
        String title = request.title().trim();
        try {
            jdbc.update("INSERT INTO PT_MENU_AMN (MENU_ID, MENU_LVL, MENU_NM, PARENT_ID, USR_TPC, SORT_ORDER,"
                            + " UYN, SCRN_MRK_YN, FS_RGM, LS_CHGM, FSRG_DTM, LSCHG_DTM) VALUES (?, ?, ?, ?, ?, ?, 'Y', 'Y', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                    id, String.valueOf(depth), title, parent == null ? null : parent.id(), userType, order, admin, admin);
        } catch (DuplicateKeyException error) { throw duplicate(); }
        return new MenuResponse(id, parent == null ? null : parent.id(), title, order, userType, depth);
    }

    private boolean exists(String id) {
        return !jdbc.queryForList("SELECT MENU_ID FROM PT_MENU_AMN WHERE MENU_ID = ?", String.class, id).isEmpty();
    }

    private String requireUserType(String userType, boolean lock) {
        if (userType == null || userType.isBlank() || userType.length() > 10) throw bad("Choose a user type");
        String type = userType.trim();
        var matches = jdbc.queryForList("SELECT SIMP_C FROM MG_COMN_C_AMN WHERE SIMP_TPC = 'USR_TPC' AND SIMP_C = ?"
                + (lock ? " FOR UPDATE" : ""), String.class, type);
        if (matches.isEmpty()) throw bad("User type not found");
        return type;
    }

    private Parent parent(String id, String userType, boolean lock) {
        if (id == null || id.isBlank()) return null;
        var parents = jdbc.query("SELECT MENU_ID, MENU_NM, MENU_LVL, USR_TPC FROM PT_MENU_AMN WHERE MENU_ID = ?"
                        + (lock ? " FOR UPDATE" : ""),
                (row, index) -> new Parent(row.getString("MENU_ID"), row.getString("MENU_NM"),
                        switch (String.valueOf(row.getString("MENU_LVL"))) { case "0" -> 0; case "1" -> 1; case "2" -> 2; default -> -1; }, row.getString("USR_TPC")), id);
        if (parents.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Parent menu not found");
        Parent parent = parents.getFirst();
        if (!userType.equals(parent.userType() == null ? null : parent.userType().trim())) throw bad("The parent must belong to the selected user type");
        if (parent.depth() < 0 || parent.depth() >= 2) throw bad("New menus can only be registered at depths 0, 1, and 2");
        if (!validId(parent.id(), idPrefix(userType))) throw bad("The parent menu ID has an invalid format");
        return parent;
    }

    private static String idPrefix(String userType) {
        return userType != null && "99".equals(userType.trim()) ? ADMIN_PREFIX : "";
    }

    private static String idBody(String id) {
        return id.regionMatches(true, 0, ADMIN_PREFIX, 0, ADMIN_PREFIX.length()) ? id.substring(ADMIN_PREFIX.length()) : id;
    }

    private static boolean validId(String id, String prefix) {
        return id != null && id.startsWith(prefix) && id.substring(prefix.length()).matches(ID_BODY_PATTERN);
    }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static ResponseStatusException duplicate() { return new ResponseStatusException(HttpStatus.CONFLICT, "This menu ID already exists. Choose a different ID."); }
    record Parent(String id, String title, int depth, String userType) {}
    public record Match(String menuId, String title, String userType) {}
    public record Recommendation(int depth, String parentId, String parentTitle, String userType, String top, String middle, String leaf, List<Match> matches) {}
    public record Availability(boolean available) {}
    public record CreateRequest(String menuId, String parentId, String title, String userType) {}
    public record MenuResponse(String menuId, String parentId, String title, int sortOrder, String userType, int depth) {}
}
