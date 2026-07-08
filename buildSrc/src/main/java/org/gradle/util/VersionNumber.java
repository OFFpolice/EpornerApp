package org.gradle.util;

import java.io.Serializable;
import java.util.Objects;

public class VersionNumber implements Comparable<VersionNumber>, Serializable {
    public static final VersionNumber UNKNOWN = new VersionNumber(0, 0, 0, null);

    private final int major;
    private final int minor;
    private final int micro;
    private final String qualifier;

    public VersionNumber(int major, int minor, int micro, String qualifier) {
        this.major = major;
        this.minor = minor;
        this.micro = micro;
        this.qualifier = qualifier;
    }

    public int getMajor() { return major; }
    public int getMinor() { return minor; }
    public int getMicro() { return micro; }
    public String getQualifier() { return qualifier; }

    public static VersionNumber parse(String versionString) {
        if (versionString == null || versionString.trim().isEmpty()) {
            return UNKNOWN;
        }
        try {
            String[] parts = versionString.split("[.-]");
            int major = parts.length > 0 ? Integer.parseInt(parts[0]) : 0;
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            int micro = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            String qualifier = parts.length > 3 ? parts[3] : null;
            return new VersionNumber(major, minor, micro, qualifier);
        } catch (Exception e) {
            return UNKNOWN;
        }
    }

    @Override
    public int compareTo(VersionNumber other) {
        if (this.major != other.major) return Integer.compare(this.major, other.major);
        if (this.minor != other.minor) return Integer.compare(this.minor, other.minor);
        if (this.micro != other.micro) return Integer.compare(this.micro, other.micro);
        return 0;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VersionNumber)) return false;
        VersionNumber that = (VersionNumber) o;
        return major == that.major && minor == that.minor && micro == that.micro && Objects.equals(qualifier, that.qualifier);
    }

    @Override
    public int hashCode() {
        return Objects.hash(major, minor, micro, qualifier);
    }

    @Override
    public String toString() {
        return String.format("%d.%d.%d%s", major, minor, micro, qualifier != null ? "-" + qualifier : "");
    }
}
