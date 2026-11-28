package ch.so.agi.jenkins.gretl;

import hudson.Extension;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import jenkins.model.GlobalConfiguration;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;

@Extension
@Symbol("gretl")
public final class GretlConfiguration extends GlobalConfiguration {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,63}");
    private static final Pattern IMAGE = Pattern.compile("sogis/gretl:[23]@sha256:[0-9a-f]{64}");

    private String productName = "GRETL";
    private String organizationName = "";
    private String brandLogo = "plugin/jenkins-gretl/img/collection.svg";
    private String sourceUrl;
    private String sourceCredentialsId;
    private List<String> branches = new ArrayList<>(List.of("main"));
    private List<Profile> profiles = new ArrayList<>();

    public GretlConfiguration() {
        load();
    }

    public static GretlConfiguration get() {
        return GlobalConfiguration.all().getInstance(GretlConfiguration.class);
    }

    public String getProductName() {
        return productName;
    }

    @DataBoundSetter
    public void setProductName(String productName) {
        if (productName.isBlank() || productName.length() > 80) {
            throw new IllegalArgumentException("productName benötigt einen Namen bis 80 Zeichen.");
        }
        this.productName = productName;
        save();
    }

    public String getOrganizationName() {
        return organizationName;
    }

    @DataBoundSetter
    public void setOrganizationName(String organizationName) {
        if (organizationName.length() > 80) {
            throw new IllegalArgumentException("organizationName erlaubt höchstens 80 Zeichen.");
        }
        this.organizationName = organizationName;
        save();
    }

    public String getBrandLogo() {
        return brandLogo;
    }

    @DataBoundSetter
    public void setBrandLogo(String brandLogo) {
        if (!brandLogo.equals("plugin/jenkins-gretl/img/collection.svg")
                && !brandLogo.matches("userContent/[A-Za-z0-9][A-Za-z0-9_-]{0,70}\\.(?:svg|png|webp)")) {
            throw new IllegalArgumentException("brandLogo benötigt ein lokales Jenkins-Logo.");
        }
        this.brandLogo = brandLogo;
        save();
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    @DataBoundSetter
    public void setSourceUrl(String sourceUrl) {
        URI uri = URI.create(sourceUrl);
        String scheme = uri.getScheme();
        String user = uri.getRawUserInfo();
        if (scheme == null
                || !Set.of("https", "ssh", "git").contains(scheme)
                || uri.getHost() == null
                || uri.getFragment() != null
                || uri.getQuery() != null
                || (user != null && (!scheme.equals("ssh") || user.contains(":") || user.contains("%")))) {
            throw new IllegalArgumentException("sourceUrl benötigt eine Git-URL ohne Zugangsdaten.");
        }
        this.sourceUrl = sourceUrl;
        save();
    }

    public String getSourceCredentialsId() {
        return sourceCredentialsId;
    }

    @DataBoundSetter
    public void setSourceCredentialsId(String sourceCredentialsId) {
        this.sourceCredentialsId = sourceCredentialsId;
        save();
    }

    public List<String> getBranches() {
        return List.copyOf(branches);
    }

    @DataBoundSetter
    public void setBranches(List<String> branches) {
        this.branches = validateBranches(branches);
        save();
    }

    private static List<String> validateBranches(List<String> branches) {
        if (branches.isEmpty() || new HashSet<>(branches).size() != branches.size()) {
            throw new IllegalArgumentException("branches benötigt mindestens einen eindeutigen Git-Branchnamen.");
        }
        for (String branch : branches) {
            if (!branch.matches("[A-Za-z0-9][A-Za-z0-9/_.-]{0,79}")
                    || branch.contains("..")
                    || branch.contains("//")
                    || branch.endsWith("/")
                    || branch.endsWith(".")) {
                throw new IllegalArgumentException("branches enthält einen ungültigen Git-Branchnamen.");
            }
            for (String part : branch.split("/")) {
                if (part.startsWith(".") || part.endsWith(".lock")) {
                    throw new IllegalArgumentException("branches enthält einen ungültigen Git-Branchnamen.");
                }
            }
        }
        return new ArrayList<>(branches);
    }

    public List<Profile> getProfiles() {
        return List.copyOf(profiles);
    }

    @DataBoundSetter
    public void setProfiles(List<Profile> profiles) {
        Set<String> names = new HashSet<>();
        for (Profile profile : profiles) {
            if (!names.add(profile.getName())) {
                throw new IllegalArgumentException("Doppeltes GRETL-Profil: " + profile.getName());
            }
            if ((profile.getDatabaseUrl() == null) != (profile.getDatabaseCredentialsId() == null)) {
                throw new IllegalArgumentException(
                        "databaseUrl und databaseCredentialsId müssen im Profil " + profile.getName()
                                + " gemeinsam gesetzt werden.");
            }
        }
        this.profiles = new ArrayList<>(profiles);
        save();
    }

    public static final class Profile {
        private final String name;
        private final String nodeLabel;
        private final String image;
        private final List<String> branches;
        private String databaseUrl;
        private String databaseCredentialsId;

        @DataBoundConstructor
        public Profile(String name, String nodeLabel, String image, List<String> branches) {
            if (!IDENTIFIER.matcher(name).matches() || !IDENTIFIER.matcher(nodeLabel).matches()) {
                throw new IllegalArgumentException("Profilname und nodeLabel müssen einzelne Bezeichner sein.");
            }
            if (!IMAGE.matcher(image).matches()) {
                throw new IllegalArgumentException("image benötigt das Original-GRETL-Image 2 oder 3 mit SHA-256-Digest.");
            }
            this.name = name;
            this.nodeLabel = nodeLabel;
            this.image = image;
            this.branches = validateBranches(branches);
        }

        public String getName() {
            return name;
        }

        public String getNodeLabel() {
            return nodeLabel;
        }

        public List<String> getBranches() {
            return List.copyOf(branches);
        }

        public String getImage() {
            return image;
        }

        public String getDatabaseUrl() {
            return databaseUrl;
        }

        @DataBoundSetter
        public void setDatabaseUrl(String databaseUrl) {
            if (databaseUrl == null || databaseUrl.isBlank()) {
                this.databaseUrl = null;
                return;
            }
            String message = "databaseUrl benötigt eine PostgreSQL-JDBC-Adresse mit Host und Datenbank. "
                    + "Als Option ist sslmode zulässig. Zugangsdaten kommen aus Jenkins Credentials.";
            if (!databaseUrl.startsWith("jdbc:postgresql://")) {
                throw new IllegalArgumentException(message);
            }
            URI address;
            try {
                address = URI.create(databaseUrl.substring("jdbc:".length()));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(message);
            }
            String database = address.getRawPath();
            String options = address.getRawQuery();
            if (address.getHost() == null
                    || address.getPort() == 0
                    || address.getPort() > 65535
                    || address.getRawUserInfo() != null
                    || address.getRawFragment() != null
                    || database == null
                    || !database.matches("/[A-Za-z0-9_][A-Za-z0-9_.-]*")
                    || (options != null && !options.matches("sslmode=(disable|allow|prefer|require|verify-ca|verify-full)"))) {
                throw new IllegalArgumentException(message);
            }
            this.databaseUrl = databaseUrl;
        }

        public String getDatabaseCredentialsId() {
            return databaseCredentialsId;
        }

        @DataBoundSetter
        public void setDatabaseCredentialsId(String databaseCredentialsId) {
            this.databaseCredentialsId = databaseCredentialsId == null || databaseCredentialsId.isBlank()
                    ? null
                    : databaseCredentialsId;
        }
    }
}
