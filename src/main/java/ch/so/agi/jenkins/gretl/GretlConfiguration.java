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

    private String sourceUrl;
    private String sourceCredentialsId;
    private String branch = "main";
    private List<Profile> profiles = new ArrayList<>();

    public GretlConfiguration() {
        load();
    }

    public static GretlConfiguration get() {
        return GlobalConfiguration.all().getInstance(GretlConfiguration.class);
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

    public String getBranch() {
        return branch;
    }

    @DataBoundSetter
    public void setBranch(String branch) {
        if (!branch.matches("[A-Za-z0-9][A-Za-z0-9/_.-]{0,79}")
                || branch.contains("..")
                || branch.contains("//")
                || branch.endsWith("/")
                || branch.endsWith(".")
                || branch.endsWith(".lock")) {
            throw new IllegalArgumentException("branch benötigt einen gültigen Git-Branchnamen.");
        }
        this.branch = branch;
        save();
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
        }
        this.profiles = new ArrayList<>(profiles);
        save();
    }

    public static final class Profile {
        private final String name;
        private final String nodeLabel;
        private final String image;

        @DataBoundConstructor
        public Profile(String name, String nodeLabel, String image) {
            if (!IDENTIFIER.matcher(name).matches() || !IDENTIFIER.matcher(nodeLabel).matches()) {
                throw new IllegalArgumentException("Profilname und nodeLabel müssen einzelne Bezeichner sein.");
            }
            if (!IMAGE.matcher(image).matches()) {
                throw new IllegalArgumentException("image benötigt das Original-GRETL-Image 2 oder 3 mit SHA-256-Digest.");
            }
            this.name = name;
            this.nodeLabel = nodeLabel;
            this.image = image;
        }

        public String getName() {
            return name;
        }

        public String getNodeLabel() {
            return nodeLabel;
        }

        public String getImage() {
            return image;
        }
    }
}
