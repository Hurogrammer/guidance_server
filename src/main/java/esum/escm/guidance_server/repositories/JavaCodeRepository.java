package esum.escm.guidance_server.repositories;

import esum.escm.guidance_server.codeupload.CodeSourceKey;
import esum.escm.guidance_server.entities.JavaCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface JavaCodeRepository extends JpaRepository<JavaCode, CodeSourceKey> {
    @Query("select code.id as id, code.revision as revision from JavaCode code where code.id = :id")
    Optional<Revision> findRevision(@Param("id") CodeSourceKey id);

    @Query(value = """
            SELECT `PACKAGE`, CLASS_NAME, CLASS_TYPE, IMPORTS, CODE, LANGUAGE_NAME, CODE_REVISION
            FROM JAVA_CODES WHERE `PACKAGE` = :packageName AND CLASS_NAME = :className FOR UPDATE
            """, nativeQuery = true)
    Optional<JavaCode> lockSource(@Param("packageName") String packageName, @Param("className") String className);

    interface Revision {
        CodeSourceKey getId();
        long getRevision();
    }
}
