package esum.escm.guidance_server.codeupload;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.Serializable;

@Embeddable
public record CodeSourceKey(
        @Column(name = "`PACKAGE`", nullable = false, length = 200) String packageName,
        @Column(name = "CLASS_NAME", nullable = false, length = 200) String className) implements Serializable {
    public String reference() {
        return packageName + "." + className;
    }

    public static CodeSourceKey fromReference(String reference) {
        // An empty package is encoded with a leading dot, including for filenames with extensions.
        int separator = reference.startsWith(".") ? 0 : reference.lastIndexOf('.');
        if (separator < 0 || separator == reference.length() - 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Source code not found.");
        }
        return new CodeSourceKey(reference.substring(0, separator), reference.substring(separator + 1));
    }
}
