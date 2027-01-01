package com.flyrank.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.flyrank.platform.ai.provider.AIProvider;
import com.flyrank.platform.membership.MembershipRole;
import com.flyrank.platform.membership.TenantMembership;
import com.flyrank.platform.membership.TenantMembershipRepository;
import com.flyrank.platform.notification.EmailNotificationProvider;
import com.flyrank.platform.notification.WebhookNotificationProvider;
import com.flyrank.platform.support.TestPostgresDatabaseInitializer;
import com.flyrank.platform.tenant.Tenant;
import com.flyrank.platform.tenant.TenantRepository;
import com.flyrank.platform.user.PlatformUser;
import com.flyrank.platform.user.PlatformUserRepository;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "app.ai.poll-interval-ms=3600000",
        "app.notifications.poll-interval-ms=3600000"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = TestPostgresDatabaseInitializer.class)
@Tag("integration")
@Tag("security")
class PlatformWorkflowIntegrationTests {

    private static final String PASSWORD = "correct horse battery staple";
    private static final String CONFIGURATION = """
            {
              "title": "Contact us",
              "description": "Send us a message",
              "submitButtonLabel": "Submit",
              "theme": {
                "primaryColor": "#123456",
                "backgroundColor": "#ffffff",
                "textColor": "#222222"
              },
              "fields": [
                {"name": "email", "label": "Email", "type": "email", "required": true}
              ]
            }
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private PlatformUserRepository userRepository;

    @Autowired
    private TenantMembershipRepository membershipRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private AIProvider aiProvider;

    @MockitoBean
    private EmailNotificationProvider emailNotificationProvider;

    @MockitoBean
    private WebhookNotificationProvider webhookNotificationProvider;

    private final List<String> tenantSlugs = new ArrayList<>();
    private final List<String> userEmails = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (String slug : tenantSlugs) {
            tenantRepository.findBySlug(slug).ifPresent(tenantRepository::delete);
        }
        for (String email : userEmails) {
            userRepository.findByEmailIgnoreCase(email).ifPresent(userRepository::delete);
        }
        tenantSlugs.clear();
        userEmails.clear();
    }

    @Test
    void registrationCreatesOwnerOrganizationAndAllowsLoginAndLogout() throws Exception {
        Owner owner = registerOwner();

        assertThat(owner.tenant().getId()).isNotNull();
        assertThat(membershipRepository.findByTenant_IdAndUser_Id(
                owner.tenant().getId(), owner.user().getId()))
                .get()
                .extracting(TenantMembership::getRole)
                .isEqualTo(MembershipRole.OWNER);

        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("email", owner.email())
                        .param("password", "incorrect password"))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/login?error"));

        MockHttpSession anonymousSession = new MockHttpSession();
        MockHttpSession session = login(owner.email(), anonymousSession);
        assertThat(session).isNotSameAs(anonymousSession);
        assertThat(anonymousSession.isInvalid()).isTrue();
        assertThat(session.getId()).isNotBlank();
        mockMvc.perform(get("/dashboard").session(session))
                .andExpect(status().isOk());

        mockMvc.perform(post("/logout").session(session).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(session.isInvalid()).isTrue();

        mockMvc.perform(get("/dashboard"))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void ownerCanCreateUpdateAndPublishWidgetConfiguration() throws Exception {
        Owner owner = registerOwner();
        MockHttpSession session = selectTenant(login(owner.email()), owner.tenant());

        mockMvc.perform(post("/tenant/select")
                        .session(session)
                        .param("tenantId", owner.tenant().getId().toString()))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/widgets")
                        .session(session)
                        .with(csrf().useInvalidToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Invalid CSRF","slug":"invalid-csrf","configuration":%s}
                                """.formatted(CONFIGURATION)))
                .andExpect(status().isForbidden());

        MvcResult created = mockMvc.perform(post("/api/v1/widgets")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Contact Widget","slug":"contact-widget","configuration":%s}
                                """.formatted(CONFIGURATION)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andReturn();

        var createdBody = objectMapper.readTree(created.getResponse().getContentAsString());
        UUID widgetId = UUID.fromString(createdBody.get("id").asString());
        UUID publicId = UUID.fromString(createdBody.get("publicId").asString());

        MvcResult publicConfig = mockMvc.perform(get("/public/v1/widgets/{id}/config", publicId))
                .andExpect(status().isOk())
                .andExpect(header().exists("ETag"))
                .andExpect(jsonPath("$.title").value("Contact us"))
                .andReturn();
        String etag = publicConfig.getResponse().getHeader("ETag");

        mockMvc.perform(get("/public/v1/widgets/{id}/config", publicId).header("If-None-Match", etag))
                .andExpect(status().isNotModified());

        mockMvc.perform(put("/api/v1/widgets/{id}", widgetId)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Updated Contact Widget","slug":"updated-contact-widget",
                                 "configuration":%s,"version":1}
                                """.formatted(CONFIGURATION)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Updated Contact Widget"))
                .andExpect(jsonPath("$.version").value(2));

        MvcResult updatedPublicConfig = mockMvc.perform(get("/public/v1/widgets/{id}/config", publicId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(updatedPublicConfig.getResponse().getHeader("ETag")).isNotEqualTo(etag);
    }

    @Test
    void memberCannotManageWidgetsAndCannotSelectAnotherTenantsOrganization() throws Exception {
        Owner owner = registerOwner();
        String memberEmail = unique("member") + "@example.test";
        userEmails.add(memberEmail);
        PlatformUser member = userRepository.saveAndFlush(
                new PlatformUser(memberEmail, passwordEncoder.encode(PASSWORD), "Member User"));
        TenantMembership membership = new TenantMembership(owner.tenant(), member);
        membership.setRole(MembershipRole.MEMBER);
        membershipRepository.saveAndFlush(membership);

        MockHttpSession memberSession = selectTenant(login(memberEmail), owner.tenant());
        mockMvc.perform(post("/api/v1/widgets")
                        .session(memberSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Forbidden","slug":"forbidden","configuration":%s}
                                """.formatted(CONFIGURATION)))
                .andExpect(status().isForbidden());

        Owner unrelatedOwner = registerOwner();
        mockMvc.perform(post("/tenant/select")
                        .session(memberSession)
                        .with(csrf())
                        .param("tenantId", unrelatedOwner.tenant().getId().toString()))
                .andExpect(status().isForbidden());
    }

    private Owner registerOwner() throws Exception {
        String email = unique("owner") + "@example.test";
        String slug = unique("organization");
        userEmails.add(email);
        tenantSlugs.add(slug);

        mockMvc.perform(post("/register")
                        .with(csrf())
                        .param("email", email)
                        .param("password", PASSWORD)
                        .param("displayName", "Test Owner")
                        .param("organizationName", "Test Organization")
                        .param("organizationSlug", slug))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .redirectedUrl("/login?registered"));

        PlatformUser user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
        Tenant tenant = tenantRepository.findBySlug(slug).orElseThrow();
        return new Owner(email, user, tenant);
    }

    private MockHttpSession login(String email) throws Exception {
        return login(email, null);
    }

    private MockHttpSession login(String email, MockHttpSession existingSession) throws Exception {
        MockHttpServletRequestBuilder loginRequest = post("/login")
                .with(csrf())
                .param("email", email)
                .param("password", PASSWORD);
        if (existingSession != null) {
            loginRequest.session(existingSession);
        }
        MvcResult result = mockMvc.perform(loginRequest)
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private MockHttpSession selectTenant(MockHttpSession session, Tenant tenant) throws Exception {
        MvcResult result = mockMvc.perform(post("/tenant/select")
                        .session(session)
                        .with(csrf())
                        .param("tenantId", tenant.getId().toString()))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    private record Owner(String email, PlatformUser user, Tenant tenant) {
    }
}
