package org.avni_integration_service.tanuh.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

// A photo answer is the address of an uploaded file: http or https, a host, and a path naming a file, in S3, MinIO or
// any other storage. A phone whose upload did not finish leaves the bare file name ("<uuid>.jpg") instead. Whether the
// address is the organisation's own storage is for Avni to say when it signs it.
public final class PhotoAddresses {
    private PhotoAddresses() {
    }

    public record Address(String scheme, String host, String path) {
    }

    // The parts of an uploaded file's address, or empty when the answer is not one. A host the URI parser does not take,
    // such as a docker-compose service name with an underscore, is read from the address's authority.
    public static Optional<Address> parse(String photoUrl) {
        if (photoUrl == null || photoUrl.isBlank()) return Optional.empty();
        URI uri;
        try {
            uri = new URI(photoUrl.trim());
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) return Optional.empty();
        String host = uri.getHost() != null ? uri.getHost() : hostOf(uri.getRawAuthority());
        String path = uri.getPath();
        if (host == null || host.isEmpty() || path == null || path.length() <= 1 || path.endsWith("/")) return Optional.empty();
        return Optional.of(new Address(scheme, host, path));
    }

    // The number, from 1, of the first photo that is not an uploaded file's address.
    public static OptionalInt firstNotUploaded(List<String> photoUrls) {
        for (int i = 0; i < photoUrls.size(); i++)
            if (parse(photoUrls.get(i)).isEmpty()) return OptionalInt.of(i + 1);
        return OptionalInt.empty();
    }

    private static String hostOf(String authority) {
        if (authority == null) return null;
        String host = authority.substring(authority.lastIndexOf('@') + 1);
        int port = host.lastIndexOf(':');
        if (port >= 0 && !host.endsWith("]")) host = host.substring(0, port);
        return host;
    }
}
