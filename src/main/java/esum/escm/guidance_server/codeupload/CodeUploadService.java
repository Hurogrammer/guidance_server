package esum.escm.guidance_server.codeupload;

import esum.escm.guidance_server.content.ContentService;
import esum.escm.guidance_server.entities.JavaCode;
import esum.escm.guidance_server.repositories.JavaCodeRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

@Service
public class CodeUploadService {
    private static final Pattern IF_MATCH = Pattern.compile('"' + "[0-9a-f]{64}" + '"');
    private static final HexFormat HEX = HexFormat.of();
    private final JavaCodeRepository sources;
    private final ContentService content;
    private final TransactionTemplate creates;

    public CodeUploadService(JavaCodeRepository sources, ContentService content, PlatformTransactionManager transactions) {
        this.sources = sources;
        this.content = content;
        this.creates = new TransactionTemplate(transactions);
        this.creates.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(readOnly = true)
    public Source get(String blockId) {
        var key = CodeSourceKey.fromReference(content.codeReference(blockId));
        var existing = sources.findById(key).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Source code not found."));
        return new Source(existing.getId().packageName(), existing.getId().className(), existing.getClassType(),
                existing.getLanguageName(), existing.getCode());
    }

    public Result create(String menuId, String userType, String admin, CodeUploadRequest request) {
        var source = request.validated();
        var key = new CodeSourceKey(source.packageName(), source.className());
        try {
            return creates.execute(status -> {
                var existing = sources.findRevision(key);
                if (existing.isPresent()) return conflict(existing.get());
                try {
                    sources.saveAndFlush(new JavaCode(key, source.classType(), source.imports(), source.code(), source.languageName()));
                } catch (DataIntegrityViolationException error) {
                    throw new SourceInsertFailure(error);
                }
                content.attachCode(menuId, userType, key.reference(), source.description(), source.allowAi(), admin);
                return new Result(HttpStatus.CREATED, null);
            });
        } catch (SourceInsertFailure error) {
            // Hibernate must roll back the failed insert before reading the winning transaction.
            return sources.findRevision(key).map(CodeUploadService::conflict).orElseThrow(error::databaseError);
        }
    }

    @Transactional
    public Result replace(String menuId, String userType, String admin, CodeUploadRequest request, String ifMatch) {
        if (ifMatch == null) throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "Confirm the replacement first.");
        if (!IF_MATCH.matcher(ifMatch).matches()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid code revision.");
        var source = request.validated();
        var revision = sources.lockSource(source.packageName(), source.className());
        if (revision.isEmpty()) return new Result(HttpStatus.PRECONDITION_FAILED, null);
        var existing = revision.get();
        // The locked entity carries the stored key, including its original case.
        var key = existing.getId();
        String current = token(key, existing.getRevision());
        if (!ifMatch.equals('"' + current + '"')) return new Result(HttpStatus.PRECONDITION_FAILED, current);

        existing.replace(source.classType(), source.imports(), source.code(), source.languageName());
        content.attachCode(menuId, userType, key.reference(), source.description(), source.allowAi(), admin);
        content.updateLinkedCodeAllowAi(key.reference(), source.allowAi());
        return new Result(HttpStatus.NO_CONTENT, null);
    }

    private static Result conflict(JavaCodeRepository.Revision existing) {
        return new Result(HttpStatus.CONFLICT, token(existing.getId(), existing.getRevision()));
    }

    private static String token(CodeSourceKey key, long revision) {
        String value = HEX.formatHex(key.packageName().getBytes(StandardCharsets.UTF_8)) + ':'
                + HEX.formatHex(key.className().getBytes(StandardCharsets.UTF_8)) + ':' + revision;
        try {
            return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable", error);
        }
    }

    record Result(HttpStatus status, String revision) {}
    record Source(String packageName, String className, String classType, String languageName, String code) {}

    private static class SourceInsertFailure extends RuntimeException {
        SourceInsertFailure(DataIntegrityViolationException cause) { super(cause); }
        DataIntegrityViolationException databaseError() { return (DataIntegrityViolationException) getCause(); }
    }
}
