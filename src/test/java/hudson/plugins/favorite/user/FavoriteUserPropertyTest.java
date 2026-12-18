package hudson.plugins.favorite.user;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Sets;
import hudson.model.FreeStyleProject;
import hudson.model.Item;
import hudson.model.User;
import hudson.security.ACL;
import java.util.List;
import jenkins.model.Jenkins;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.Issue;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class FavoriteUserPropertyTest {

    private JenkinsRule rule;

    private User bob;

    private FavoriteUserProperty property;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        this.rule = rule;

        bob = User.getById("bob", true);
        property = new FavoriteUserProperty();
        bob.addProperty(property);
    }

    @Test
    void testMigration() {
        setupAuthorizationStrategy();
        property.favorites.add("foo");
        property.favorites.add("bar");
        property.favorites.add("baz");

        assertFalse(property.hasFavorite("foo"));
        assertFalse(property.hasFavorite("bar"));
        assertFalse(property.hasFavorite("baz"));

        property.readResolve();

        assertTrue(property.hasFavorite("foo"));
        assertTrue(property.hasFavorite("bar"));
        assertTrue(property.hasFavorite("baz"));

        assertEquals(ImmutableList.copyOf(property.getAllFavorites()), ImmutableList.copyOf(property.getFavorites()));
    }

    @Test
    void lazyDeletionGetAllFavorites() throws Exception {
        setupAuthorizationStrategy();
        rule.createFolder("f").createProject(FreeStyleProject.class, "z");

        rule.createFreeStyleProject("d");

        property.addFavorite("a");
        property.addFavorite("b");
        property.addFavorite("c");
        property.addFavorite("d");
        property.addFavorite("f/z");

        // a,b,c do not exist and should be removed
        assertEquals(Sets.newHashSet("d", "f/z"), property.getAllFavorites());
    }

    @Test
    void lazyDeletionGetFavorites() throws Exception {
        setupAuthorizationStrategy();
        rule.createFolder("f").createProject(FreeStyleProject.class, "z");
        rule.createFreeStyleProject("d");

        property.addFavorite("a");
        property.addFavorite("b");
        property.addFavorite("c");
        property.addFavorite("d");
        property.addFavorite("f/z");

        // a,b,c do not exist and should be removed
        assertEquals(ImmutableSet.of("d", "f/z"), ImmutableSet.copyOf(property.getFavorites()));
    }

    @Issue("JENKINS-76073")
    @Test
    void discoverOnlyPermissions() throws Exception {
        FreeStyleProject read = rule.createFreeStyleProject("read");
        FreeStyleProject discover = rule.createFreeStyleProject("discover");
        property.addFavorite("p");
        rule.jenkins.setSecurityRealm(rule.createDummySecurityRealm());
        MockAuthorizationStrategy authorizationStrategy = new MockAuthorizationStrategy();
        authorizationStrategy.grant(Item.DISCOVER).onItems(discover).to("bob");
        authorizationStrategy.grant(Item.READ).onItems(read).to("bob");
        rule.jenkins.setAuthorizationStrategy(authorizationStrategy);

        try (var context = ACL.as(bob)) {
            property.addFavorite("discover");
            property.addFavorite("read");
            assertThat(property.isJobFavorite("discover"), is(true));
            assertThat(property.isJobFavorite("read"), is(true));
            assertEquals(ImmutableSet.of("read"), ImmutableSet.copyOf(property.getAllFavorites()));
        }
    }

    @Test
    void userCanOnlyAccessOwnFavorites() throws Exception {
        rule.createFreeStyleProject("bobsJob");
        rule.createFreeStyleProject("alicesJob");
        MockAuthorizationStrategy authorizationStrategy = setupAuthorizationStrategy();
        authorizationStrategy.grant(Jenkins.ADMINISTER).everywhere().to("admin");

        User alice = User.getById("alice", true);
        FavoriteUserProperty aliceProperty = new FavoriteUserProperty();
        alice.addProperty(aliceProperty);
        User admin = User.getById("admin", true);

        property.addFavorite("bobsJob");
        aliceProperty.addFavorite("alicesJob");

        try (var context = ACL.as(bob)) {
            assertEquals(List.of("bobsJob"), favoriteNames(property));
            assertThat(aliceProperty.getFavoritesSortedByDisplayName().isEmpty(), is(true));
        }
        try (var context = ACL.as(alice)) {
            assertEquals(List.of("alicesJob"), favoriteNames(aliceProperty));
            assertThat(property.getFavoritesSortedByDisplayName().isEmpty(), is(true));
        }
        try (var context = ACL.as(admin)) {
            assertThat(property.getFavoritesSortedByDisplayName().isEmpty(), is(true));
            assertThat(aliceProperty.getFavoritesSortedByDisplayName().isEmpty(), is(true));
        }

        try (JenkinsRule.WebClient client = rule.createWebClient()) {
            client.getOptions().setThrowExceptionOnFailingStatusCode(false);

            HtmlPage anonymous = client.goTo("user/bob/favorites/");
            assertTrue(anonymous.getUrl().getPath().endsWith("/login"));
            assertFalse(anonymous.getWebResponse().getContentAsString().contains("bobsJob"));

            client.login("bob");
            HtmlPage own = client.goTo("user/bob/favorites/");
            assertEquals(200, own.getWebResponse().getStatusCode());
            assertTrue(own.getWebResponse().getContentAsString().contains("bobsJob"));

            assertEquals(403, client.goTo("user/alice/favorites/").getWebResponse().getStatusCode());
        }

        try (JenkinsRule.WebClient client = rule.createWebClient()) {
            client.login("admin");
            HtmlPage bobsPage = client.goTo("user/bob/favorites/");
            assertEquals(200, bobsPage.getWebResponse().getStatusCode());
            assertFalse(bobsPage.getWebResponse().getContentAsString().contains("bobsJob"));
        }
    }

    private static List<String> favoriteNames(FavoriteUserProperty p) {
        return p.getFavoritesSortedByDisplayName().stream().map(Item::getFullName).toList();
    }

    private MockAuthorizationStrategy setupAuthorizationStrategy() {
        rule.jenkins.setSecurityRealm(rule.createDummySecurityRealm());
        MockAuthorizationStrategy authorizationStrategy = new MockAuthorizationStrategy();
        authorizationStrategy.grant(Jenkins.READ, Item.READ).everywhere().toAuthenticated();
        rule.jenkins.setAuthorizationStrategy(authorizationStrategy);
        return authorizationStrategy;
    }
}
