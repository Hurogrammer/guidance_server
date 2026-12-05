package esum.escm.guidance_server.codeupload;

import esum.escm.guidance_server.GuidanceJpaTestConfig;
import esum.escm.guidance_server.content.ContentService;
import esum.escm.guidance_server.content.VideoStorage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "JAVA_CODES_DB_TEST", matches = "true")
class CodeUploadDatabaseTest {
    private static final String LEGACY_PACKAGE = "p".repeat(200);
    private static final String LEGACY_CLASS = "C".repeat(200);
    private static JdbcTemplate jdbc;
    private static CodeUploadService service;
    private static ContentService content;
    private static AnnotationConfigApplicationContext context;
    @TempDir static Path videoDirectory;

    @BeforeAll static void prepareDatabase() throws IOException {
        String url = System.getenv("JAVA_CODES_TEST_JDBC_URL");
        assertNotNull(url, "Provide the isolated MySQL JDBC URL");
        assertTrue(Pattern.matches("jdbc:(mariadb|mysql)://127\\.0\\.0\\.1:[0-9]+/java_codes_test", url),
                "Use a loopback-only, empty java_codes_test database");
        var database = new DriverManagerDataSource(url.replaceFirst("^jdbc:mysql:", "jdbc:mariadb:"), System.getenv("JAVA_CODES_TEST_USER"),
                System.getenv("JAVA_CODES_TEST_PASSWORD"));
        var connectionProperties = new Properties();
        connectionProperties.setProperty("useServerPrepStmts", "true");
        database.setConnectionProperties(connectionProperties);
        jdbc = new JdbcTemplate(database);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()", Integer.class));
        jdbc.execute("""
                CREATE TABLE `JAVA_CODES` (
                  `CLASS_TYPE` VARCHAR(2000), `PACKAGE` VARCHAR(200) NOT NULL,
                  `CLASS_NAME` VARCHAR(200) NOT NULL, `CODE` LONGTEXT NOT NULL,
                  `IMPORTS` LONGTEXT, `LANGUAGE_NAME` VARCHAR(2000) NOT NULL,
                  PRIMARY KEY (`PACKAGE`, `CLASS_NAME`)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
                """);
        jdbc.execute("CREATE TABLE PT_MENU_AMN (MENU_ID VARCHAR(20) PRIMARY KEY, USR_TPC VARCHAR(10)) ENGINE=InnoDB");
        jdbc.execute("""
                INSERT INTO PT_MENU_AMN VALUES ('menu-a', '01'), ('menu-b', '01'), ('menu-legacy', '01'),
                    ('shared-menu', '01'), ('shared-other', '01'), ('ADMIN01001001', '99'), ('ADMIN01001002', '99')
                """);
        jdbc.execute("""
                CREATE TABLE `CONTENT BLOCKS` (
                    ID VARCHAR(36) PRIMARY KEY, MENU_ID VARCHAR(20), SORT_ORDER INT NOT NULL, TYPE VARCHAR(10) NOT NULL,
                    BODY LONGTEXT NOT NULL, CONTENT LONGBLOB, FILE_NAME VARCHAR(255), CONTENT_TYPE VARCHAR(127),
                    FILE_SIZE BIGINT NOT NULL DEFAULT 0, CREATED_BY VARCHAR(15) NOT NULL, ALLOW_AI INT NOT NULL DEFAULT 0,
                    IS_OPENED INT NOT NULL DEFAULT 1,
                    UPDATED_AT TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
                    INDEX (MENU_ID, SORT_ORDER, ID),
                    CONSTRAINT CK_CONTENT_BLOCK_TYPE CHECK (TYPE IN ('text', 'image', 'video', 'file'))
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        jdbc.execute(Files.readString(Path.of("sql/java-codes-upload.sql")));
        jdbc.execute(Files.readString(Path.of("sql/code-content-block-type.sql")));
        jdbc.execute(Files.readString(Path.of("sql/plantuml-content-block-type.sql")));
        new ResourceDatabasePopulator(new FileSystemResource("sql/content-block-language-code.sql")).execute(database);
        jdbc.update("INSERT INTO `JAVA_CODES` (`PACKAGE`, `CLASS_NAME`, `CLASS_TYPE`, `LANGUAGE_NAME`, `CODE`) VALUES (?, ?, 'class', 'java', 'legacy source')",
                LEGACY_PACKAGE, LEGACY_CLASS);
        jdbc.update("INSERT INTO `CONTENT BLOCKS` (ID, MENU_ID, SORT_ORDER, TYPE, BODY, CREATED_BY) VALUES ('legacy-code', 'menu-legacy', 1, 'code', ?, 'admin')",
                LEGACY_PACKAGE + "." + LEGACY_CLASS);
        jdbc.update("INSERT INTO `CONTENT BLOCKS` (ID, MENU_ID, SORT_ORDER, TYPE, FILE_NAME, BODY, CREATED_BY) VALUES ('legacy-image', 'menu-legacy', 2, 'image', 'photo.png', 'Image description', 'admin')");
        new ResourceDatabasePopulator(new FileSystemResource("sql/code-block-descriptions.sql")).execute(database);
        jdbc.update("UPDATE `CONTENT BLOCKS` SET BODY = 'Existing code description' WHERE ID = 'legacy-code'");
        jdbc.execute("""
                CREATE TABLE UPLOADED_CODES_COMMENT (
                    `PACKAGE` VARCHAR(200), `CLASS` VARCHAR(200), MENU_ID INT, `COMMENT` LONGTEXT
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
                """);
        new ResourceDatabasePopulator(new FileSystemResource("sql/page-code-comments.sql")).execute(database);
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> database);
        context.registerBean(JdbcTemplate.class, () -> jdbc);
        context.registerBean(VideoStorage.class, () -> new VideoStorage(videoDirectory.toString()));
        context.register(GuidanceJpaTestConfig.class, ContentService.class, CodeUploadService.class);
        context.refresh();
        content = context.getBean(ContentService.class);
        service = context.getBean(CodeUploadService.class);
    }

    @AfterAll static void closeContext() {
        if (context != null) context.close();
    }

    @Test void publishesPlantUmlSourceAndPreviewTogetherAndDeletesBoth() throws IOException {
        String diagram = "@startuml\r\nAlice -> Bob: 안녕\r\n@enduml\r\n' ";
        // Backslashes could double the packet size when bound as text SQL.
        String source = diagram + "\\".repeat(10 * 1024 * 1024 - diagram.getBytes(StandardCharsets.UTF_8).length);
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><text>안녕</text></svg>"
                .getBytes(StandardCharsets.UTF_8);
        String menu = "ADMIN01001002";
        var block = content.createPlantUml(menu, "99", "admin", "안내.puml", source, 0, svg);
        try {
            assertEquals(block, content.list(menu, "99").stream()
                    .filter(item -> item.id().equals(block.id())).findFirst().orElseThrow());
            assertEquals(source, block.body());
            assertEquals("/api/files/" + block.id(), block.fileUrl());
            var preview = content.file(block.id());
            assertEquals("image/svg+xml", preview.contentType());
            assertArrayEquals(svg, preview.resource().getContentAsByteArray());
            assertThrows(ResponseStatusException.class,
                    () -> content.update(block.id(), new ContentService.UpdateRequest("different", null, null), "admin"));
            assertEquals(0, content.setOpened(block.id(), new ContentService.OpenStateRequest(0)).isOpened());
        } finally {
            content.delete(block.id());
        }
        assertThrows(ResponseStatusException.class, () -> content.file(block.id()));
        assertTrue(content.list(menu, "99").stream().noneMatch(item -> item.id().equals(block.id())));
    }

    @Test void savesExactSourceWithLongImportsAndPublishesItsReferenceOnlyOnTheUploadingPage() {
        String imports = "import java.util.List;\n".repeat(100).stripTrailing();
        var source = new CodeUploadRequest("record", "org.예제", "RecordName", imports,
                "\ufeffpackage org.예제;\r\n" + imports.replace("\n", "\r\n") + "\r\n\t// A 🚀\r\nrecord RecordName() {}\r\n",
                " Java ", "Example record\nfor this page", 0);
        var saved = create("menu-a", null, source);
        assertEquals(HttpStatus.CREATED, saved.status());
        var row = jdbc.queryForMap("SELECT * FROM `JAVA_CODES` WHERE BINARY `PACKAGE`=? AND BINARY `CLASS_NAME`=?",
                source.packageName(), source.className());
        assertEquals("record", row.get("CLASS_TYPE"));
        assertEquals(source.packageName(), row.get("PACKAGE"));
        assertEquals(source.className(), row.get("CLASS_NAME"));
        assertEquals(source.imports(), row.get("IMPORTS"));
        assertEquals(source.code(), row.get("CODE"));
        assertEquals("java", row.get("LANGUAGE_NAME"));
        var block = content.list("menu-a").getFirst();
        assertEquals("code", block.type());
        assertEquals("org.예제.RecordName", block.fileName());
        assertEquals(source.description(), block.body());
        assertEquals("", jdbc.queryForObject("SELECT BODY FROM `CONTENT BLOCKS` WHERE ID = ?", String.class, block.id()));
        assertEquals(0, block.allowAi());
        assertEquals("not eng", block.languageCode());
        assertNull(block.fileUrl());
        assertEquals(source.code(), service.get(block.id()).code());
        assertTrue(content.list("menu-b").stream().noneMatch(item -> block.fileName().equals(item.fileName())));
        assertTrue(content.list("ADMIN01001001", "99").stream().noneMatch(item -> block.fileName().equals(item.fileName())));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> content.list("menu-a", "99")).getStatusCode());
    }

    @Test void migratesLongLegacyReferencesAndAllowsDescriptionEdits() {
        var blocks = content.list("menu-legacy");
        var code = blocks.getFirst();
        assertEquals(LEGACY_PACKAGE + "." + LEGACY_CLASS, code.fileName());
        assertEquals("Existing code description", code.body());
        assertEquals("Existing code description", jdbc.queryForObject(
                "SELECT `COMMENT` FROM UPLOADED_CODES_COMMENT WHERE MENU_ID = 'menu-legacy'", String.class));
        assertEquals(code.fileName(), jdbc.queryForObject("SELECT FILE_NAME FROM `CONTENT BLOCKS` WHERE ID='legacy-code'", String.class));
        assertEquals("photo.png", blocks.get(1).fileName());
        assertEquals("Image description", blocks.get(1).body());

        var edited = content.update(code.id(), new ContentService.UpdateRequest("Updated\nnotes", null, null), "admin");
        assertEquals("Updated\nnotes", edited.body());
        assertEquals(code.fileName(), edited.fileName());
        assertEquals("legacy source", service.get(code.id()).code());
        var cleared = content.update(code.id(), new ContentService.UpdateRequest("", null, null), "admin");
        assertEquals("", cleared.body());
        assertEquals("", content.list("menu-legacy").getFirst().body());
        assertEquals("Existing code description", jdbc.queryForObject("SELECT BODY FROM `CONTENT BLOCKS` WHERE ID = ?", String.class, code.id()));
    }

    @Test void editsAndDeletesOnlyTheCommentForTheSelectedPage() {
        var ordinary = new CodeUploadRequest(null, "", "shared.v1.js", null,
                "console.log(1);", "javascript", "Ordinary description", 1);
        var operator = new CodeUploadRequest(null, "", "Shared.v1.js", null,
                "console.log(1);", "javascript", "Operator description", 1);
        var other = new CodeUploadRequest(null, "", "shared.v1.js", null,
                "console.log(1);", "javascript", "Other page description", 1);
        assertEquals(HttpStatus.CREATED, create("shared-menu", null, ordinary).status());
        var conflict = create("ADMIN01001002", "99", operator);
        assertEquals(HttpStatus.CONFLICT, conflict.status());
        assertEquals(HttpStatus.NO_CONTENT, replace("ADMIN01001002", "99", operator, quote(conflict.revision())).status());
        var otherConflict = create("shared-other", null, other);
        assertEquals(HttpStatus.CONFLICT, otherConflict.status());
        assertEquals(HttpStatus.NO_CONTENT, replace("shared-other", null, other, quote(otherConflict.revision())).status());
        var ordinaryBlock = content.list("shared-menu").getFirst();
        var operatorBlock = content.list("ADMIN01001002", "99").getFirst();
        assertEquals("Ordinary description", ordinaryBlock.body());
        assertEquals("Operator description", operatorBlock.body());
        assertEquals(operatorBlock, content.list("ADMIN01001002").getFirst());
        assertEquals("ADMIN01001002", operatorBlock.menuId());
        assertEquals("Operator description", jdbc.queryForObject("""
                SELECT `COMMENT` FROM UPLOADED_CODES_COMMENT WHERE MENU_ID = 'ADMIN01001002'
                """, String.class));
        assertEquals(ordinaryBlock.fileName(), operatorBlock.fileName());

        var edit = new ContentService.UpdateRequest("Edited description", null, null);
        var saved = content.update(ordinaryBlock.id(), edit, "admin");
        assertEquals("Edited description", saved.body());
        assertEquals("Edited description", content.list("shared-menu").getFirst().body());
        assertEquals("Other page description", content.list("shared-other").getFirst().body());
        assertEquals("Operator description", content.list("ADMIN01001002", "99").getFirst().body());
        assertEquals(ordinary.code(), service.get(operatorBlock.id()).code());
        assertEquals("Edited description", jdbc.queryForObject("""
                SELECT `COMMENT` FROM UPLOADED_CODES_COMMENT
                WHERE MENU_ID = 'shared-menu' AND `PACKAGE` = '' AND `CLASS` = 'shared.v1.js'
                """, String.class));

        content.delete(ordinaryBlock.id());
        assertTrue(content.list("shared-menu").isEmpty());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM UPLOADED_CODES_COMMENT WHERE MENU_ID = 'shared-menu'", Integer.class));
        assertEquals("Other page description", content.list("shared-other").getFirst().body());
        assertEquals("Operator description", content.list("ADMIN01001002", "99").getFirst().body());
    }

    @Test void replacesAnAttachedFileAndPreservesItsDescriptionAndFoldedState() throws IOException {
        var upload = content.upload(new MockMultipartFile("file", "original.txt", "text/plain", new byte[]{1, 2}), "file", "admin");
        var request = new ContentService.CreateRequest("file", "File description", upload.url(), null, null, null);
        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ResponseStatusException.class, () -> content.create("menu-b", request, "other")).getStatusCode());
        var block = content.create("menu-b", request, "admin");
        assertArrayEquals(new byte[]{1, 2}, fileBytes(block.id()));
        content.setOpened(block.id(), new ContentService.OpenStateRequest(0));

        var replacement = content.upload(new MockMultipartFile("file", "replacement.txt", "text/plain", new byte[]{3, 4, 5}),
                "file", "admin");
        var updated = content.update(block.id(), new ContentService.UpdateRequest(null, replacement.url(), null), "admin");
        assertEquals(block.id(), updated.id());
        assertEquals("File description", updated.body());
        assertEquals(0, updated.isOpened());
        assertEquals("replacement.txt", content.file(block.id()).name());
        assertArrayEquals(new byte[]{3, 4, 5}, fileBytes(block.id()));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM `CONTENT BLOCKS` WHERE ID = ?", Integer.class,
                replacement.url().substring("/api/files/".length())));
        content.delete(block.id());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class, () -> content.file(block.id())).getStatusCode());
    }

    @Test void readsDiskVideoAndRemovesItAfterDeletingTheBlock() throws IOException {
        byte[] video = HexFormat.of().parseHex("000000186674797069736f6d00000000");
        var upload = content.upload(new MockMultipartFile("file", "clip.mp4", "video/mp4", video), "video", "admin");
        var request = new ContentService.CreateRequest("video", "Caption", upload.url(), null, null, null);
        var block = content.create("menu-b", request, "admin");
        assertEquals(VideoStorage.REFERENCE_BYTES, jdbc.queryForObject(
                "SELECT OCTET_LENGTH(CONTENT) FROM `CONTENT BLOCKS` WHERE ID = ?", Integer.class, block.id()));
        assertArrayEquals(video, fileBytes(block.id()));
        content.delete(block.id());
        try (var files = Files.list(videoDirectory)) {
            assertEquals(0, files.count());
        }
    }

    private byte[] fileBytes(String id) throws IOException {
        try (var stream = content.file(id).resource().getInputStream()) {
            return stream.readAllBytes();
        }
    }

    @Test void rollsBackSourceWhenAttachingToAnUnknownMenu() {
        var source = new CodeUploadRequest(null, "", "rollback.py", null, "print(1)", "Python", null, null);
        var error = assertThrows(ResponseStatusException.class, () -> create("missing", null, source));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM `JAVA_CODES` WHERE `CLASS_NAME`='rollback.py'", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM `CONTENT BLOCKS` WHERE MENU_ID='missing'", Integer.class));
    }

    @Test void concurrentInsertCreatesOneRowAndStaleConfirmDoesNotReplaceIt() throws Exception {
        var initial = new CodeUploadRequest(null, "", "script.py", null, "one", "Python", "Operator notes", 1);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { start.await(); return create("ADMIN01001001", "99", initial); });
            var b = pool.submit(() -> { start.await(); return create("ADMIN01001001", "99", initial); });
            start.countDown();
            var results = List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
            assertEquals(1, results.stream().filter(row -> row.status() == HttpStatus.CREATED).count());
            var conflict = results.stream().filter(row -> row.status() == HttpStatus.CONFLICT).findFirst().orElseThrow();
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM `JAVA_CODES` WHERE `LANGUAGE_NAME`='python'", Integer.class));
            assertEquals(1, content.list("ADMIN01001001", "99").getFirst().allowAi());
            assertEquals("eng", content.list("ADMIN01001001", "99").getFirst().languageCode());
            String confirmed = quote(conflict.revision());
            assertEquals(HttpStatus.NO_CONTENT, replace("ADMIN01001001", "99", python("two", 1), confirmed).status());
            var stale = replace("menu-b", null, python("세", 0), confirmed);
            assertEquals(HttpStatus.PRECONDITION_FAILED, stale.status());
            assertNotEquals(conflict.revision(), stale.revision());
            assertEquals("two", jdbc.queryForObject("SELECT `CODE` FROM `JAVA_CODES` WHERE `LANGUAGE_NAME`='python'", String.class));
            assertEquals(1, content.list("ADMIN01001001", "99").getFirst().allowAi());
            var replaced = replace("menu-b", null, python("세", 0), quote(stale.revision()));
            assertEquals(HttpStatus.NO_CONTENT, replaced.status());
            var operator = content.list("ADMIN01001001", "99");
            assertEquals(1, operator.size());
            assertEquals(".script.py", operator.getFirst().fileName());
            assertEquals("Operator notes", operator.getFirst().body());
            assertEquals("세", service.get(operator.getFirst().id()).code());
            assertEquals(0, operator.getFirst().allowAi());
            // Replacing the shared source changes ALLOW_AI and LANGUAGE_CODE on every linked page.
            assertEquals("not eng", operator.getFirst().languageCode());
            assertEquals(".script.py", content.list("menu-b").getFirst().fileName());
            assertEquals("", content.list("menu-b").getFirst().body());
            assertEquals(0, content.list("menu-b").getFirst().allowAi());
            assertEquals("not eng", content.list("menu-b").getFirst().languageCode());
            assertEquals("세", jdbc.queryForObject("SELECT `CODE` FROM `JAVA_CODES` WHERE `LANGUAGE_NAME`='python'", String.class));
        }
    }

    private CodeUploadService.Result create(String menu, String userType, CodeUploadRequest source) {
        return service.create(menu, userType, "admin", source);
    }

    private CodeUploadService.Result replace(String menu, String userType, CodeUploadRequest source, String token) {
        return service.replace(menu, userType, "admin", source, token);
    }

    private static CodeUploadRequest python(String code, int allowAi) {
        return new CodeUploadRequest(null, "", "script.py", null, code, "Python", null, allowAi);
    }

    private static String quote(String revision) {
        return '"' + revision + '"';
    }
}
