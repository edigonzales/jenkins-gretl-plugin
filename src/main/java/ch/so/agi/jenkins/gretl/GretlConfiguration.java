package ch.so.agi.jenkins.gretl;

import hudson.Extension;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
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
    private String automationUser;
    private List<String> scheduleBranches = new ArrayList<>();
    private List<String> scheduleProfiles = new ArrayList<>();
    private int retainedBuilds = 50;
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

    boolean discoversBranches() {
        return branches.contains("*");
    }

    boolean allowsBranch(String branch) {
        return branch != null && (discoversBranches() || branches.contains(branch));
    }

    public String getAutomationUser() {
        return automationUser;
    }

    @DataBoundSetter
    public void setAutomationUser(String automationUser) {
        if (automationUser != null && !automationUser.isBlank()
                && !automationUser.matches("[A-Za-z0-9][A-Za-z0-9_.@-]{0,127}")) {
            throw new IllegalArgumentException("automationUser benötigt eine Jenkins-Benutzer-ID.");
        }
        this.automationUser = automationUser == null || automationUser.isBlank() ? null : automationUser;
        save();
    }

    public List<String> getScheduleBranches() {
        return scheduleBranches == null ? List.of() : List.copyOf(scheduleBranches);
    }

    @DataBoundSetter
    public void setScheduleBranches(List<String> scheduleBranches) {
        this.scheduleBranches = scheduleBranches.isEmpty() ? new ArrayList<>() : validateBranches(scheduleBranches);
        save();
    }

    public List<String> getScheduleProfiles() {
        return scheduleProfiles == null ? List.of() : List.copyOf(scheduleProfiles);
    }

    @DataBoundSetter
    public void setScheduleProfiles(List<String> scheduleProfiles) {
        if (new HashSet<>(scheduleProfiles).size() != scheduleProfiles.size()
                || scheduleProfiles.stream().anyMatch(name -> !IDENTIFIER.matcher(name).matches())) {
            throw new IllegalArgumentException("scheduleProfiles benötigt eindeutige Profilnamen.");
        }
        this.scheduleProfiles = new ArrayList<>(scheduleProfiles);
        save();
    }

    public int getRetainedBuilds() {
        return retainedBuilds == 0 ? 50 : retainedBuilds;
    }

    @DataBoundSetter
    public void setRetainedBuilds(int retainedBuilds) {
        if (retainedBuilds < 1 || retainedBuilds > 1000) {
            throw new IllegalArgumentException("retainedBuilds muss zwischen 1 und 1000 liegen.");
        }
        this.retainedBuilds = retainedBuilds;
        save();
    }

    @DataBoundSetter
    public void setBranches(List<String> branches) {
        this.branches = validateBranchSelection(branches);
        save();
    }

    private static List<String> validateBranchSelection(List<String> branches) {
        return List.of("*").equals(branches) ? new ArrayList<>(branches) : validateBranches(branches);
    }

    private static List<String> validateBranches(List<String> branches) {
        if (branches == null || branches.isEmpty() || new HashSet<>(branches).size() != branches.size()) {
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
        var volumeLocks = new HashMap<String, String>();
        for (Profile profile : profiles) {
            if (!names.add(profile.getName())) {
                throw new IllegalArgumentException("Doppeltes GRETL-Profil: " + profile.getName());
            }
            if ((profile.getDatabaseUrl() == null) != (profile.getDatabaseCredentialsId() == null)) {
                throw new IllegalArgumentException(
                        "databaseUrl und databaseCredentialsId müssen im Profil " + profile.getName()
                                + " gemeinsam gesetzt werden.");
            }
            for (Volume volume : profile.getVolumes()) {
                if (volume.getReadOnly()) {
                    continue;
                }
                String lock = profile.getLockResource();
                if (lock == null) {
                    throw new IllegalArgumentException(
                            "Ein schreibbares Volume benötigt lockResource im Profil " + profile.getName() + ".");
                }
                String previous = volumeLocks.putIfAbsent(volume.getName(), lock);
                if (previous != null && !previous.equals(lock)) {
                    throw new IllegalArgumentException(
                            "Schreibprofile für Volume " + volume.getName() + " benötigen denselben lockResource.");
                }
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
        private Integer cpus;
        private Integer memoryMiB;
        private String lockResource;
        private List<Volume> volumes;
        private String notificationTo;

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
            this.branches = validateBranchSelection(branches);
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

        boolean allowsBranch(String branch) {
            return branches.contains("*") || branches.contains(branch);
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

        public Integer getCpus() {
            return cpus;
        }

        @DataBoundSetter
        public void setCpus(Integer cpus) {
            if (cpus != null && cpus < 1) {
                throw new IllegalArgumentException("cpus benötigt eine positive ganze Zahl.");
            }
            this.cpus = cpus;
        }

        public Integer getMemoryMiB() {
            return memoryMiB;
        }

        @DataBoundSetter
        public void setMemoryMiB(Integer memoryMiB) {
            if (memoryMiB != null && memoryMiB < 6) {
                throw new IllegalArgumentException("memoryMiB benötigt mindestens 6 MiB.");
            }
            this.memoryMiB = memoryMiB;
        }

        public String getLockResource() {
            return lockResource;
        }

        @DataBoundSetter
        public void setLockResource(String lockResource) {
            if (lockResource != null && !IDENTIFIER.matcher(lockResource).matches()) {
                throw new IllegalArgumentException("lockResource benötigt einen einzelnen Ressourcennamen.");
            }
            this.lockResource = lockResource;
        }

        public List<Volume> getVolumes() {
            return volumes == null ? List.of() : List.copyOf(volumes);
        }

        @DataBoundSetter
        public void setVolumes(List<Volume> volumes) {
            Set<String> targets = new HashSet<>();
            for (Volume volume : volumes) {
                if (!targets.add(volume.getTarget())) {
                    throw new IllegalArgumentException("Doppeltes Volume-Ziel im Profil " + name + ": " + volume.getTarget());
                }
            }
            this.volumes = new ArrayList<>(volumes);
        }

        public String getNotificationTo() {
            return notificationTo;
        }

        @DataBoundSetter
        public void setNotificationTo(String notificationTo) {
            if (notificationTo == null || notificationTo.isBlank()) {
                this.notificationTo = null;
                return;
            }
            if (notificationTo.length() > 254
                    || !notificationTo.matches("[A-Za-z0-9._+%-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")) {
                throw new IllegalArgumentException("notificationTo benötigt eine einzelne E-Mail-Adresse.");
            }
            this.notificationTo = notificationTo;
        }
    }

    public static final class Volume {
        private final String name;
        private final String target;
        private final Boolean readOnly;

        @DataBoundConstructor
        public Volume(String name, String target, Boolean readOnly) {
            if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9_.-]+")
                    || target == null || !IDENTIFIER.matcher(target).matches()) {
                throw new IllegalArgumentException("Ein Volume benötigt einen Docker-Namen und einen einzelnen Zielalias.");
            }
            this.name = name;
            this.target = target;
            this.readOnly = readOnly == null || readOnly;
        }

        public String getName() {
            return name;
        }

        public String getTarget() {
            return target;
        }

        public Boolean getReadOnly() {
            return readOnly;
        }
    }
}
