package ch.so.agi.jenkins.gretl;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.commons.fileupload2.core.DiskFileItem;
import org.apache.commons.fileupload2.core.DiskFileItemFactory;
import org.apache.commons.fileupload2.core.FileUploadException;
import org.apache.commons.fileupload2.jakarta.servlet5.JakartaServletDiskFileUpload;
import org.kohsuke.stapler.StaplerRequest2;

record GretlSubmission(
        String token, Map<String, String> values, Map<String, DiskFileItem> files,
        Map<String, String> originalNames, Path requestDirectory)
        implements AutoCloseable {
    private static final int MAX_PARTS = 26;
    private static final int MAX_METADATA_BYTES = 2 * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    static GretlSubmission read(StaplerRequest2 request) throws IOException {
        if (request.getQueryString() != null) {
            throw new IllegalArgumentException("Startwerte müssen im Formular stehen.");
        }
        String type = request.getContentType();
        if (type != null && type.startsWith("multipart/form-data")) {
            return multipart(request);
        }
        if (type == null || !type.startsWith("application/x-www-form-urlencoded")) {
            throw new IllegalArgumentException("Die Startanfrage benötigt ein Formular.");
        }
        request.setCharacterEncoding(StandardCharsets.UTF_8.name());
        if (request.getParameterMap().size() >= MAX_PARTS) {
            throw new IllegalArgumentException("Das Formular enthält zu viele Felder.");
        }
        Map<String, String> values = new LinkedHashMap<>();
        request.getParameterMap().forEach((id, entries) -> {
            if (entries.length != 1) {
                throw new IllegalArgumentException("Der Parameter „" + id + "“ kommt mehrfach vor.");
            }
            values.put(id, entries[0]);
        });
        return new GretlSubmission(values.remove("token"), values, Map.of(), Map.of(), null);
    }

    private static GretlSubmission multipart(StaplerRequest2 request) throws IOException {
        Path directory = GretlUploads.allocateRequest();
        boolean accepted = false;
        try {
            var parser = new JakartaServletDiskFileUpload(DiskFileItemFactory.builder().setPath(directory).get());
            parser.setMaxFileCount(MAX_PARTS);
            parser.setMaxPartHeaderSize(8192);
            parser.setMaxFileSize(16L * 1024 * 1024);
            parser.setMaxSize(64L * 1024 * 1024);

            Map<String, String> fields = new LinkedHashMap<>();
            Map<String, DiskFileItem> files = new LinkedHashMap<>();
            for (DiskFileItem part : parser.parseRequest(request)) {
                String id = part.getFieldName();
                if (fields.containsKey(id) || files.containsKey(id)) {
                    throw new IllegalArgumentException("Der Parameter „" + id + "“ kommt mehrfach vor.");
                }
                if (part.isFormField()) {
                    if (part.getSize() > (id.equals("payload") ? MAX_METADATA_BYTES : 8192)) {
                        throw new IllegalArgumentException("Der Parameter „" + id + "“ ist zu lang.");
                    }
                    fields.put(id, part.getString(StandardCharsets.UTF_8));
                } else {
                    files.put(id, part);
                }
            }
            String token = fields.remove("token");
            String dto = fields.remove("payload");
            if (!fields.isEmpty() || dto == null) {
                throw new IllegalArgumentException("Die Übertragung benötigt genau einen Formularinhalt.");
            }
            MultipartValues decoded;
            try {
                decoded = JSON.readValue(dto, MultipartValues.class);
            } catch (IOException e) {
                throw new IllegalArgumentException("Die Formularwerte konnten nicht gelesen werden.", e);
            }
            if (decoded == null || decoded.values() == null || decoded.originalNames() == null
                    || !files.keySet().equals(decoded.originalNames().keySet())
                    || decoded.values().containsValue(null) || decoded.originalNames().containsValue(null)) {
                throw new IllegalArgumentException("Die Dateifelder stimmen nicht mit dem Formularinhalt überein.");
            }
            accepted = true;
            return new GretlSubmission(token, decoded.values(), files, decoded.originalNames(), directory);
        } catch (FileUploadException e) {
            throw new IllegalArgumentException("Die Dateiübertragung ist ungültig oder überschreitet das Transferlimit.", e);
        } finally {
            if (!accepted) {
                GretlUploads.removeTemporary(directory);
            }
        }
    }

    private record MultipartValues(Map<String, String> values, Map<String, String> originalNames) {}

    @Override
    public void close() {
        GretlUploads.removeTemporary(requestDirectory);
    }
}
