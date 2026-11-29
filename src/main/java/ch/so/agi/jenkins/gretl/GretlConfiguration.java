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

    private ExecutionDefaults defaults;
    private ResourceLimits limits;
    private ProcessingDatabase processingDatabase;
    private List<Volume> volumes;
    private List<Notification> notifications;
    private List<WriteLock> locks;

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
        requireUnique(profiles.stream().map(Profile::getName).toList(), "profiles");
        this.profiles = new ArrayList<>(profiles);
        save();
    }

    public ExecutionDefaults getDefaults() {
        return defaults;
    }


    @DataBoundSetter
    public void setDefaults(ExecutionDefaults defaults) {
        this.defaults = defaults;
        save();
    }

    public ResourceLimits getLimits() {
        return limits;
    }


    @DataBoundSetter
    public void setLimits(ResourceLimits limits) {
        this.limits = limits;
        save();
    }

    public ProcessingDatabase getProcessingDatabase() {
        return processingDatabase;
    }


    @DataBoundSetter
    public void setProcessingDatabase(ProcessingDatabase processingDatabase) {
        this.processingDatabase = processingDatabase;
        save();
    }

    public List<Volume> getVolumes() {
        return volumes == null ? List.of() : List.copyOf(volumes);
    }


    @DataBoundSetter
    public void setVolumes(List<Volume> volumes) {
        requireUnique(volumes.stream().map(Volume::getAlias).toList(), "volumes");
        var volumeLocks = new HashMap<String, String>();
        for (Volume volume : volumes) {
            if (!volume.getReadOnly()) {
                String previous = volumeLocks.putIfAbsent(volume.getName(), volume.getLockResource());
                if (previous != null && !previous.equals(volume.getLockResource())) {
                    throw new IllegalArgumentException(
                            "Schreibzugriffe auf Volume " + volume.getName() + " benötigen denselben lockResource.");
                }
            }
        }
        this.volumes = new ArrayList<>(volumes);
        save();
    }

    public List<Notification> getNotifications() {
        return notifications == null ? List.of() : List.copyOf(notifications);
    }

    @DataBoundSetter
    public void setNotifications(List<Notification> notifications) {
        requireUnique(notifications.stream().map(Notification::getAlias).toList(), "notifications");
        this.notifications = new ArrayList<>(notifications);
        save();
    }

    public List<WriteLock> getLocks() {
        return locks == null ? List.of() : List.copyOf(locks);
    }


    @DataBoundSetter
    public void setLocks(List<WriteLock> locks) {
        requireUnique(locks.stream().map(WriteLock::getName).toList(), "locks");
        this.locks = new ArrayList<>(locks);
        save();
    }

    private static void requireUnique(List<String> names, String field) {
        if (new HashSet<>(names).size() != names.size()) {
            throw new IllegalArgumentException(field + " benötigt eindeutige Namen.");
        }
    }

    static boolean allowsBranch(List<String> branches, String branch) {
        return branches.contains("*") || branches.contains(branch);
    }

    private static String identifier(String value, String field) {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " benötigt einen einzelnen Bezeichner.");
        }
        return value;
    }

    public static final class Profile {
        private final String name;
        private final String nodeLabel;
        private final String image;
        private final List<String> branches;
        private ExecutionDefaults defaults;

        @DataBoundConstructor
        public Profile(String name, String nodeLabel, String image, List<String> branches) {
            this.name = identifier(name, "Profilname");
            this.nodeLabel = identifier(nodeLabel, "nodeLabel");
            if (image == null || !IMAGE.matcher(image).matches()) {
                throw new IllegalArgumentException("image benötigt das Original-GRETL-Image 2 oder 3 mit SHA-256-Digest.");
            }
            this.image = image;
            this.branches = validateBranchSelection(branches);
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

        public List<String> getBranches() {
            return List.copyOf(branches);
        }

        public ExecutionDefaults getDefaults() {
            return defaults;
        }


        @DataBoundSetter
        public void setDefaults(ExecutionDefaults defaults) { this.defaults = defaults; }
    }

    public static final class ProcessingDatabase {
        private final String databaseUrl;
        private final String databaseCredentialsId;
        private final List<String> branches;

        @DataBoundConstructor
        public ProcessingDatabase(String databaseUrl, String databaseCredentialsId, List<String> branches) {
            String message = "databaseUrl benötigt eine PostgreSQL-JDBC-Adresse mit Host und Datenbank. "
                    + "Als Option ist sslmode zulässig. Zugangsdaten kommen aus Jenkins Credentials.";
            if (databaseUrl == null || !databaseUrl.startsWith("jdbc:postgresql://")) {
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
            if (databaseCredentialsId == null || databaseCredentialsId.isBlank()) {
                throw new IllegalArgumentException("Die Processing-DB benötigt eine Jenkins-Credential-ID.");
            }
            this.databaseUrl = databaseUrl;
            this.databaseCredentialsId = databaseCredentialsId;
            this.branches = validateBranchSelection(branches);
        }

        public String getDatabaseUrl() {
            return databaseUrl;
        }

        public String getDatabaseCredentialsId() {
            return databaseCredentialsId;
        }

        public List<String> getBranches() {
            return List.copyOf(branches);
        }

    }

    public static class ResourceLimits {
        private final Integer cpus;
        private final Integer memoryMiB;

        @DataBoundConstructor
        public ResourceLimits(Integer cpus, Integer memoryMiB) {
            if (cpus != null && cpus < 1) {
                throw new IllegalArgumentException("cpus benötigt eine positive ganze Zahl.");
            }
            if (memoryMiB != null && memoryMiB < 6) {
                throw new IllegalArgumentException("memoryMiB benötigt mindestens 6 MiB.");
            }
            this.cpus = cpus;
            this.memoryMiB = memoryMiB;
        }

        public Integer getCpus() {
            return cpus;
        }

        public Integer getMemoryMiB() {
            return memoryMiB;
        }

    }

    public static final class ExecutionDefaults extends ResourceLimits {
        private final String notification;
        private final String lockResource;

        @DataBoundConstructor
        public ExecutionDefaults(Integer cpus, Integer memoryMiB, String notification, String lockResource) {
            super(cpus, memoryMiB);
            this.notification = notification == null ? null : identifier(notification, "notification");
            this.lockResource = lockResource == null ? null : identifier(lockResource, "lockResource");
        }

        public String getNotification() {
            return notification;
        }

        public String getLockResource() {
            return lockResource;
        }

    }

    public static final class Volume {
        private final String alias;
        private final String name;
        private final List<String> branches;
        private final Boolean readOnly;
        private final String lockResource;

        @DataBoundConstructor
        public Volume(String alias, String name, List<String> branches, Boolean readOnly, String lockResource) {
            this.alias = identifier(alias, "Volume-Alias");
            if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9_.-]+")) {
                throw new IllegalArgumentException("Ein Volume benötigt einen gültigen Docker-Namen.");
            }
            this.name = name;
            this.branches = validateBranchSelection(branches);
            this.readOnly = readOnly == null || readOnly;
            if (!this.readOnly && lockResource == null) {
                throw new IllegalArgumentException("Schreibbares Volume „" + alias + "“ benötigt lockResource.");
            }
            this.lockResource = lockResource == null ? null : identifier(lockResource, "lockResource");
        }

        public String getAlias() {
            return alias;
        }

        public String getName() {
            return name;
        }

        public List<String> getBranches() {
            return List.copyOf(branches);
        }

        public Boolean getReadOnly() {
            return readOnly;
        }

        public String getLockResource() {
            return lockResource;
        }

    }

    public static final class Notification {
        private final String alias;
        private final String to;
        private final List<String> branches;

        @DataBoundConstructor
        public Notification(String alias, String to, List<String> branches) {
            this.alias = identifier(alias, "Benachrichtigungsalias");
            if (to == null || to.length() > 254
                    || !to.matches("[A-Za-z0-9._+%-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")) {
                throw new IllegalArgumentException("to benötigt eine einzelne E-Mail-Adresse.");
            }
            this.to = to;
            this.branches = validateBranchSelection(branches);
        }

        public String getAlias() {
            return alias;
        }

        public String getTo() {
            return to;
        }

        public List<String> getBranches() {
            return List.copyOf(branches);
        }

    }

    public static final class WriteLock {
        private final String name;
        private final List<String> branches;

        @DataBoundConstructor
        public WriteLock(String name, List<String> branches) {
            this.name = identifier(name, "Sperrname");
            this.branches = validateBranchSelection(branches);
        }

        public String getName() {
            return name;
        }

        public List<String> getBranches() {
            return List.copyOf(branches);
        }

    }
}
