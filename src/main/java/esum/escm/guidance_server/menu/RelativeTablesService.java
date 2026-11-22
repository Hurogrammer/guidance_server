package esum.escm.guidance_server.menu;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

@Service
public class RelativeTablesService {
    private final JdbcTemplate jdbc;
    private final MenuScope menus;

    public RelativeTablesService(JdbcTemplate jdbc, MenuScope menus) {
        this.jdbc = jdbc;
        this.menus = menus;
    }

    @Transactional(readOnly = true)
    public RelativeTables get(String menuId, String userType) {
        String id = menus.requireId(menuId, userType, false);
        var rows = jdbc.query("SELECT RELAVANT_TABLES FROM PT_MENU_AMN WHERE MENU_ID = ?",
                (row, index) -> new RelativeTables(id, row.getString("RELAVANT_TABLES")), id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Menu not found");
        return rows.getFirst();
    }

    @Transactional
    public RelativeTables save(String menuId, List<String> tableNames, String admin, String userType) {
        if (tableNames == null || tableNames.size() > 30)
            throw badRequest("Provide an array of at most 30 table names");
        var names = new LinkedHashSet<String>();
        for (String value : tableNames) {
            if (value == null) throw badRequest("Table names must be strings");
            String name = value.trim().toUpperCase(Locale.ROOT);
            if (name.isEmpty()) continue;
            if (!name.matches("[A-Z_][A-Z0-9_$]{0,63}"))
                throw badRequest("Use table names of up to 64 letters, numbers, underscores, or $, starting with a letter or underscore.");
            names.add(name);
        }
        String formatted = names.isEmpty() ? null : "PVS.(" + String.join("|", names) + ")";
        // A locking existence check also makes identical saves succeed on drivers reporting changed rows only.
        String id = menus.requireId(menuId, userType, true);
        jdbc.update("UPDATE PT_MENU_AMN SET RELAVANT_TABLES = ?, LSCHG_DTM = CURRENT_TIMESTAMP, LS_CHGM = ? WHERE MENU_ID = ?",
                formatted, admin, id);
        return new RelativeTables(id, formatted);
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    public record RelativeTables(String menuId, String relativeTables) {}
}
