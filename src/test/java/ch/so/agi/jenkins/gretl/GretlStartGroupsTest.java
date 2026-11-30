package ch.so.agi.jenkins.gretl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.model.Item;
import hudson.model.User;
import java.util.List;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.springframework.security.core.Authentication;

class GretlStartGroupsTest {
    @Test
    @WithJenkins
    void addsNativeReadAndBuildForRealmMembers(JenkinsRule rule) throws Exception {
        String group = "GA_Gretl_vlwaa";
        var realm = rule.createDummySecurityRealm();
        realm.addGroups("alw", group);
        realm.addGroups("no-overall-read", "no-overall-group");
        realm.addGroups("timer", group);
        rule.jenkins.setSecurityRealm(realm);
        var strategy = new MockAuthorizationStrategy();
        strategy.grant(Jenkins.READ).onRoot().to("alw", group, "timer", "central");
        strategy.grant(Jenkins.ADMINISTER).everywhere().to("admin");
        GretlConfiguration.get().setAutomationUser("timer");

        var protectedJob = rule.createProject(WorkflowJob.class, "managed");
        protectedJob.setDefinition(new GretlFlow());
        protectedJob.addProperty(new GretlStartGroups(List.of(group, "no-overall-group", "authenticated")));
        var other = rule.createProject(WorkflowJob.class, "other");
        other.setDefinition(new GretlFlow());
        strategy.grant(Item.READ, Item.BUILD).onItems(protectedJob).to("central");
        rule.jenkins.setAuthorizationStrategy(strategy);

        assertTrue(protectedJob.hasPermission2(authentication("alw"), Item.READ));
        assertTrue(protectedJob.hasPermission2(authentication("alw"), Item.BUILD));
        assertFalse(protectedJob.hasPermission2(authentication("alw"), Item.CANCEL));
        assertFalse(other.hasPermission2(authentication("alw"), Item.READ));
        assertFalse(protectedJob.hasPermission2(authentication(group), Item.READ));
        assertFalse(protectedJob.hasPermission2(authentication("no-overall-read"), Item.READ));
        assertFalse(protectedJob.hasPermission2(authentication("timer"), Item.BUILD));
        assertTrue(protectedJob.hasPermission2(authentication("central"), Item.BUILD));

        try (var client = rule.createWebClient().login("admin")) {
            rule.submit(client.getPage(protectedJob, "configure").getFormByName("config"));
        }
        assertTrue(protectedJob.hasPermission2(authentication("alw"), Item.BUILD));

        protectedJob.removeProperty(GretlStartGroups.class);
        assertFalse(protectedJob.hasPermission2(authentication("alw"), Item.READ));
        assertTrue(protectedJob.hasPermission2(authentication("central"), Item.BUILD));
    }

    private static Authentication authentication(String name) {
        return User.getById(name, true).impersonate2();
    }
}
