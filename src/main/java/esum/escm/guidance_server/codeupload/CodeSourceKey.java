package esum.escm.guidance_server.codeupload;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public record CodeSourceKey(String packageName, String className) {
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
