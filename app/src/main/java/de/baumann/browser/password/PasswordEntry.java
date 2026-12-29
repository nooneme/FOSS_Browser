package de.baumann.browser.password;

/**
 * A single saved credential. The {@code origin} is a canonical
 * {@code scheme://host[:port]} string, e.g. {@code https://example.com}.
 */
public class PasswordEntry {

    private final long id;
    private final String origin;
    private final String username;
    private final String password;
    private final long updatedAt;

    public PasswordEntry(long id, String origin, String username, String password, long updatedAt) {
        this.id = id;
        this.origin = origin;
        this.username = username == null ? "" : username;
        this.password = password == null ? "" : password;
        this.updatedAt = updatedAt;
    }

    public long getId() {
        return id;
    }

    public String getOrigin() {
        return origin;
    }

    public String getUsername() {
        return username;
    }

    public String getPassword() {
        return password;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }
}
