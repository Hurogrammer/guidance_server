package esum.escm.guidance_server.entities;

import esum.escm.guidance_server.codeupload.CodeSourceKey;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "JAVA_CODES")
public class JavaCode implements Persistable<CodeSourceKey> {
    @EmbeddedId
    private CodeSourceKey id;
    @Column(name = "CLASS_TYPE", length = 2000)
    private String classType;
    @Lob
    @Column(name = "IMPORTS", columnDefinition = "LONGTEXT")
    private String imports;
    @Lob
    @Column(name = "CODE", nullable = false, columnDefinition = "LONGTEXT")
    private String code;
    @Column(name = "LANGUAGE_NAME", nullable = false, length = 2000)
    private String languageName;
    @Column(name = "CODE_REVISION", nullable = false)
    private long revision;
    @Transient
    private boolean newSource = true;

    protected JavaCode() {}

    public JavaCode(CodeSourceKey id, String classType, String imports, String code, String languageName) {
        this.id = id;
        this.classType = classType;
        this.imports = imports;
        this.code = code;
        this.languageName = languageName;
    }

    public void replace(String classType, String imports, String code, String languageName) {
        this.classType = classType;
        this.imports = imports;
        this.code = code;
        this.languageName = languageName;
        this.revision = Math.incrementExact(revision);
    }

    @Override
    public CodeSourceKey getId() { return id; }
    public String getClassType() { return classType; }
    public String getImports() { return imports; }
    public String getCode() { return code; }
    public String getLanguageName() { return languageName; }
    public long getRevision() { return revision; }

    // Force a database insert for new sources, including when two uploads race.
    @Override
    public boolean isNew() { return newSource; }

    @PostLoad
    @PostPersist
    private void markExisting() { newSource = false; }
}
