package ch.so.agi.jenkins.gretl;

import hudson.Extension;
import hudson.model.Item;
import hudson.model.Job;
import hudson.model.JobPropertyDescriptor;
import hudson.security.ACL;
import hudson.security.SecurityRealm;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowJobProperty;
import org.kohsuke.stapler.StaplerRequest2;
import org.springframework.security.core.GrantedAuthority;

/** The additional native item permissions declared by a GRETL job's branch. */
public final class GretlStartGroups extends WorkflowJobProperty {
    final List<String> groups;

    GretlStartGroups(List<String> groups) {
        this.groups = new ArrayList<>(groups);
    }

    @Override
    public ACL decorateACL(ACL acl) {
        return owner != null && owner.getDefinition() instanceof GretlFlow ? addGroups(acl, groups) : acl;
    }

    static ACL addGroups(ACL acl, List<String> groups) {
        if (groups.isEmpty()) {
            return acl;
        }
        return ACL.lambda2((authentication, permission) -> {
            if (acl.hasPermission2(authentication, permission)) {
                return true;
            }
            if (permission != Item.READ && permission != Item.BUILD && permission != Item.DISCOVER) {
                return false;
            }
            var jenkins = Jenkins.get();
            var realm = jenkins.getSecurityRealm();
            if (!jenkins.getACL().hasPermission2(authentication, Jenkins.READ)
                    || !authentication.isAuthenticated()
                    || ACL.isAnonymous2(authentication)) {
                return false;
            }
            String automationUser = GretlConfiguration.get().getAutomationUser();
            if (automationUser != null && realm.getUserIdStrategy().equals(authentication.getName(), automationUser)) {
                return false;
            }
            var groupIds = realm.getGroupIdStrategy();
            String authenticatedGroup = SecurityRealm.AUTHENTICATED_AUTHORITY2.getAuthority();
            return authentication.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .filter(Objects::nonNull)
                    .filter(authority -> authenticatedGroup == null || !groupIds.equals(authority, authenticatedGroup))
                    .anyMatch(authority -> groups.stream().anyMatch(group -> groupIds.equals(authority, group)));
        });
    }

    @Override
    public GretlStartGroups reconfigure(StaplerRequest2 request, JSONObject form) {
        return this;
    }

    @Extension
    public static final class DescriptorImpl extends JobPropertyDescriptor {
        @Override
        public boolean isApplicable(Class<? extends Job> jobType) {
            return WorkflowJob.class.isAssignableFrom(jobType);
        }
    }
}
