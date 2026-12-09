/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.resource.node;

import jakarta.transaction.Transactional;
import jakarta.ws.rs.core.UriInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ligoj.app.AbstractAppTest;
import org.ligoj.app.api.*;
import org.ligoj.app.dao.*;
import org.ligoj.app.model.*;
import org.ligoj.app.resource.ServicePluginLocator;
import org.ligoj.app.resource.node.sample.*;
import org.ligoj.bootstrap.MatcherUtil;
import org.ligoj.bootstrap.core.resource.BusinessException;
import org.ligoj.bootstrap.core.resource.TechnicalException;
import org.ligoj.bootstrap.core.validation.ValidationJsonException;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.jpa.JpaObjectRetrievalFailureException;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.mockito.Mockito.*;

/**
 * {@link NodeResource} test cases.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = "classpath:/META-INF/spring/application-context-test.xml")
@Rollback
@Transactional
class NodeResourceTest extends AbstractAppTest {

	@Autowired
	private NodeRepository repository;
	@Autowired
	private SubscriptionRepository subscriptionRepository;

	@Autowired
	private NodeResource resource;

	@Autowired
	private ParameterValueResource parameterValueResource;

	private NodeResource resourceMock;

	@Autowired
	private ParameterValueRepository parameterValueRepository;

	@Autowired
	private ParameterRepository parameterRepository;

	@Autowired
	private TaskSampleNodeRepository taskSampleRepository;

	@Autowired
	private EventRepository eventRepository;

	@BeforeEach
	void prepare() throws IOException {
		persistEntities("csv", new Class<?>[]{Node.class, Parameter.class, Project.class, Subscription.class,
				ParameterValue.class, Event.class, DelegateNode.class}, StandardCharsets.UTF_8);
		persistSystemEntities();
	}

	@BeforeEach
	void cleanNodeCache() {
		super.clearAllCache();
	}

	/**
	 * Restore the OpenBao store a test replaced, then clear the caches it may have filled.
	 */
	@AfterEach
	void restoreStore() {
		ExternalSecretResolverTest.restoreStore(resolver);
		super.clearAllCache();
	}

	private void mockApplicationContext() {
		final var mock = new NodeResource();
		super.applicationContext.getAutowireCapableBeanFactory().autowireBean(mock);
		mock.self = mock;

		// Replace the plug-in locator
		mock.locator = mock(ServicePluginLocator.class);
		this.resourceMock = mock;
	}

	@Test
	void checkNodesStatusFiltered() throws Exception {

		// This user sees only Jenkins nodes
		mockApplicationContext();
		initSpringSecurityContext("user1");
		final var mock = resourceMock;

		// Mock the servers
		prepareEvent();

		// check status
		final var eventsCount = eventRepository.count();
		mock.checkNodesStatus();
		/*
		 * Expected count 5 changes for tools:
		 * +1: Jenkins DOWN, was UP
		 * Expected count 6 changes for
		 * subscriptions:
		 * +1: Subscription Jupiter - Jenkins, discovered, DOWN since node is DOWN
		 * Nb events =
		 * nbPreviousEvents + nbNodes x2 (Because one node implies one subscription) less the already known nodes<br> =
		 * nbPreviousEvents + nbNodes x2<br>
		 */
		Assertions.assertEquals(eventsCount + 2, eventRepository.count());
	}

	@Test
	void checkNodesStatus() throws Exception {

		// This user sees all nodes
		mockApplicationContext();
		initSpringSecurityContext(DEFAULT_USER);
		final var mock = resourceMock;

		// Mock the servers
		prepareEvent();

		// check status
		final var eventsCount = eventRepository.count();
		mock.checkNodesStatus();
		/*
		 * Expected count 5 changes for tools:
		 * +1: Jenkins DOWN, was UP <br> Expected count 6 changes for the subscriptions:
		 * +1: Subscription Jupiter - Jenkins, discovered, DOWN since node is DOWN
		 * Nb events =
		 * nbPreviousEvents + nbNodes x2 (Because one node implies one subscription) less the already known nodes<br> =
		 * nbPreviousEvents + nbNodes x2<br>
		 */
		Assertions.assertEquals(eventsCount + 23, eventRepository.count());
	}

	@Test
	void checkNodeStatusNotVisible() throws Exception {

		// This user sees only Jenkins nodes
		mockApplicationContext();
		initSpringSecurityContext("user1");
		final var mock = resourceMock;

		// Mock the servers
		prepareEvent();

		// check status
		final var eventsCount = eventRepository.count();

		// Not visible node
		Assertions.assertNull(mock.checkNodeStatus("service:id:ldap:dig"));
		Assertions.assertEquals(eventsCount, eventRepository.count());
	}

	@Test
	void checkNodeStatus() throws Exception {
		mockApplicationContext();
		final var mock = resourceMock;

		// Mock the servers
		prepareEvent();

		// check status
		final var eventsCount = eventRepository.count();

		// Visible and down node
		Assertions.assertEquals(NodeStatus.DOWN, mock.checkNodeStatus("service:id:ldap:dig"));
		Assertions.assertEquals(eventsCount + 3, eventRepository.count());
	}

	@Test
	void getNodeStatusSingleNode() throws Exception {
		mockApplicationContext();
		final var mock = resourceMock;

		// Mock the servers
		prepareEvent();

		// Visible node, but without event/check
		Assertions.assertNull(mock.getNodeStatus("service:id:ldap:dig"));

		// First check to create the event
		Assertions.assertEquals(NodeStatus.DOWN, mock.checkNodeStatus("service:id:ldap:dig"));

		// Visible and down node
		Assertions.assertEquals(NodeStatus.DOWN, mock.getNodeStatus("service:id:ldap:dig"));
	}

	/**
	 * Mock the servers for event test
	 */
	private long prepareEvent() throws Exception {
		final var servicePluginLocator = resourceMock.locator;

		// 1: service is down
		final var jira = mock(JiraPluginResource.class);
		when(servicePluginLocator.getResource(ArgumentMatchers.endsWith(":jira"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jira);
		when(servicePluginLocator.getResourceExpected(ArgumentMatchers.endsWith(":jira"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jira);
		when(jira.checkStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap())).thenReturn(false);

		// 2: service is up
		final var sonar = mock(SonarPluginResource.class);
		when(servicePluginLocator.getResource(ArgumentMatchers.contains(":sonar"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(sonar);
		when(servicePluginLocator.getResourceExpected(ArgumentMatchers.contains(":sonar"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(sonar);
		when(sonar.checkStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap())).thenReturn(true);

		// 3: service throw an exception (down)
		final var jenkins = mock(JenkinsPluginResource.class);
		when(servicePluginLocator.getResource(ArgumentMatchers.contains(":jenkins"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jenkins);
		when(servicePluginLocator.getResourceExpected(ArgumentMatchers.contains(":jenkins"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jenkins);
		when(jenkins.checkStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap()))
				.thenThrow(new TechnicalException("junit"));

		final var nbNodes = repository.findAllInstance().size();
		// Jira x2, Confluence, LDAP, Jenkins, SonarQube
		Assertions.assertTrue(nbNodes >= 6);
		return nbNodes;
	}

	@Test
	void checkNodesStatusScheduler() throws Exception {
		mockApplicationContext();
		final var mock = resourceMock;

		// data
		final var jiraNode = repository.findByName("JIRA 4");
		Assertions.assertFalse(jiraNode.isService());
		Assertions.assertFalse(jiraNode.isTool());
		Assertions.assertTrue(jiraNode.isInstance());
		Assertions.assertSame(jiraNode.getRefined(), jiraNode.getTool());

		Assertions.assertFalse(jiraNode.getRefined().isService());
		Assertions.assertTrue(jiraNode.getRefined().isTool());
		Assertions.assertFalse(jiraNode.getRefined().isInstance());
		Assertions.assertSame(jiraNode.getRefined(), jiraNode.getRefined().getTool());

		Assertions.assertTrue(jiraNode.getRefined().getRefined().isService());
		Assertions.assertFalse(jiraNode.getRefined().getRefined().isTool());
		Assertions.assertFalse(jiraNode.getRefined().getRefined().isInstance());
		Assertions.assertNull(jiraNode.getRefined().getRefined().getTool());

		// Mock the servers
		final var nbNodes = prepareEvent();

		// check status
		final var eventsCount = eventRepository.count();
		mock.checkNodesStatusScheduler();
		/*
		 * Expected count 5 changes for tools :<br> +1 : Sonar UP, discovered <br> +1 : Jenkins DOWN, was UP <br> +1 :
		 * Jira 4 was UP <br> +1 : Confluence DOWN, discovered <br> +1 : Fortify DOWN, discovered <br> +1 : vCloud DOWN,
		 * discovered <br> +1 : LDAP DOWN, discovered <br> +1 : Git DOWN, discovered <br> +1 : Subversion DOWN,
		 * discovered <br> Expected count 6 changes for subscriptions :<br> +1 : Subscription MDA - JIRA4, DOWN, was
		 * UP<br> +0 : Subscription Jupiter - JIRA6 - node has not changed, subscription is not checked<br> +1 :
		 * Subscription Jupiter - Jenkins, discovered, DOWN since node is DOWN <br> +0 : Subscription Jupiter - Sonar,
		 * discovered, node is UP, but subscription has not been checked <br> +2 : Subscription Jupiter - OpenLDAP,
		 * discovered <br> +1 : Subscription Jupiter - Confluence, discovered <br> +1 : Subscription Jupiter - Fortify,
		 * discovered <br> +1 : Subscription Jupiter - vCloud, discovered <br> +1 : Subscription Jupiter - Git, discovered
		 * <br> +1 : Subscription Jupiter - Subversion, discovered <br> +1 : Subscription Jupiter ...<br> Nb events =
		 * nbPreviousEvents + nbNodes x2 (Because one node implies one subscription + jira4/6 case) less the already
		 * know nodes<br> = nbPreviousEvents + nbNodes x2 + 1 - 1 - 1<br> = nbPreviousEvents + nbNodes x2 - 1<br>
		 */
		Assertions.assertEquals(eventsCount + nbNodes * 2 - 1, eventRepository.count());
		final var jiraEvent = eventRepository.findFirstByNodeAndTypeOrderByIdDesc(jiraNode, EventType.STATUS);
		// The managed entities are released after each node: compare the identifiers
		Assertions.assertEquals(jiraNode.getId(), jiraEvent.getNode().getId());
		Assertions.assertEquals(EventType.STATUS, jiraEvent.getType());
		Assertions.assertEquals(NodeStatus.DOWN.name(), jiraEvent.getValue());
		Assertions.assertNull(jiraEvent.getSubscription());
	}

	@Autowired
	private PlatformTransactionManager transactionManager;

	/**
	 * Run a scheduled check as the scheduler thread does: on the bean itself, without any transaction around the
	 * loop. The test transaction is suspended, so its data is invisible: the instances are given, and the events
	 * mocked.
	 */
	private EventResource runWithoutTransaction(final java.util.function.Consumer<NodeResource> scheduler) {
		mockApplicationContext();
		final var instances = repository.findAllInstance();
		final var nodes = mock(NodeRepository.class);
		when(nodes.findAllInstance()).thenReturn(instances);
		resourceMock.repository = nodes;
		final var events = mock(EventResource.class);
		ReflectionTestUtils.setField(resourceMock, "eventResource", events);
		new TransactionTemplate(transactionManager, new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_NOT_SUPPORTED))
				.executeWithoutResult(s -> scheduler.accept(resourceMock));
		return events;
	}

	/**
	 * Every node is checked by the scheduler: a release of the managed entities needing a transaction stopped the
	 * scheduled check after the first node.
	 */
	@Test
	void checkNodesStatusSchedulerWithoutTransaction() {
		final var nbNodes = repository.findAllInstance().size();
		final var events = runWithoutTransaction(NodeResource::checkNodesStatusScheduler);
		verify(events, times(nbNodes)).registerEvent(any(Node.class), eq(EventType.STATUS), any(String.class));
	}

	/**
	 * The scheduler stores what an UP node detects without a transaction around the loop: an update query needing the
	 * caller's transaction would stop the scheduled check at the first UP node.
	 */
	@Test
	void checkNodesStatusSchedulerWithoutTransactionStores() throws Exception {
		final var instances = repository.findAllInstance();
		mockApplicationContext();
		final var tool = mock(ToolPlugin.class);
		when(tool.checkStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap())).thenReturn(true);
		when(tool.getVersion(ArgumentMatchers.anyMap())).thenReturn("1.0");
		when(tool.getLastVersion()).thenReturn("2.0");
		when(tool.getCredentialExpiry(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap())).thenReturn(EXPIRY);
		when(resourceMock.locator.getResourceExpected(ArgumentMatchers.anyString(), eq(ToolPlugin.class))).thenReturn(tool);
		// The real repository, except the instances invisible outside the test transaction
		final var nodes = mock(NodeRepository.class, org.mockito.AdditionalAnswers.delegatesTo(repository));
		doReturn(instances).when(nodes).findAllInstance();
		resourceMock.repository = nodes;
		ReflectionTestUtils.setField(resourceMock, "eventResource", mock(EventResource.class));

		new TransactionTemplate(transactionManager, new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_NOT_SUPPORTED))
				.executeWithoutResult(s -> resourceMock.checkNodesStatusScheduler());
		verify(nodes, times(instances.size())).updateVersion(ArgumentMatchers.anyString(), eq("1.0"));
		verify(nodes, times(instances.size())).updateCredentialExpiry(ArgumentMatchers.anyString(), eq(EXPIRY), eq(CredentialExpirySource.DETECTED));
		final var tools = instances.stream().map(n -> n.getRefined().getId()).distinct().count();
		verify(nodes, times((int) tools)).updateLastVersion(ArgumentMatchers.anyString(), eq("2.0"));
	}

	@Test
	void checkSubscriptionsStatusSchedulerWithoutTransaction() {
		Assertions.assertDoesNotThrow(() -> runWithoutTransaction(NodeResource::checkSubscriptionsStatusScheduler));
		Assertions.assertNull(cacheManager.getCache(NodeResource.HEALTH_LOCK_CACHE).get("health.subscription"));
	}

	@Test
	void checkSubscriptionsStatusSchedulerLocked() throws Exception {
		// Another cluster member is running the same scheduled check: this member skips it
		mockApplicationContext();
		final var eventsCount = prepareSubscriptionsEvent();
		final var lock = cacheManager.getCache(NodeResource.HEALTH_LOCK_CACHE);
		lock.put("health.subscription", "other-member");
		resource.checkSubscriptionsStatusScheduler();
		Assertions.assertEquals(eventsCount, eventRepository.count());
		Assertions.assertEquals("other-member", lock.get("health.subscription").get());
	}

	@Test
	void checkNodesStatusSchedulerReleasesLock() throws Exception {
		mockApplicationContext();
		prepareEvent();
		resourceMock.checkNodesStatusScheduler();
		Assertions.assertNull(cacheManager.getCache(NodeResource.HEALTH_LOCK_CACHE).get("health.node"));
	}

	@SuppressWarnings("unchecked") // JCache reads a configuration through its raw class
	@Test
	void parameterCachesExpire() {
		// The parameter caches, holding decrypted values for the subscriptions, are not eternal
		for (final var name : List.of("node-parameters", "subscription-parameters")) {
			final var cache = (javax.cache.Cache<Object, Object>) cacheManager.getCache(name).getNativeCache();
			final var expiry = ((javax.cache.expiry.ExpiryPolicy) cache
					.getConfiguration(javax.cache.configuration.CompleteConfiguration.class).getExpiryPolicyFactory().create())
					.getExpiryForCreation();
			Assertions.assertFalse(expiry.isEternal(), name);
		}
	}

	@Test
	void checkSubscriptionsStatus() throws Exception {
		mockApplicationContext();

		// This user sees only Jenkins nodes
		initSpringSecurityContext("user1");
		final var mock = resourceMock;
		final var eventsCount = prepareSubscriptionsEvent();
		mock.checkSubscriptionsStatus();

		/*
		 * Expected changes for the instance:
		 * +1: Jenkins DOWN was UP
		 * Expected changes for the subscriptions:
		 * +1: Subscription Jenkins - was UP
		 */
		var expectedCount = eventsCount; // Initial amount

		// All nodes changed [(1* nb services)], but only Jenkins ones are
		// visible
		expectedCount += 2;

		Assertions.assertEquals(expectedCount, eventRepository.count());
	}

	private long prepareSubscriptionsEvent() throws Exception {
		// Check previous status
		final var eventsCount = eventRepository.count();
		Assertions.assertEquals(5, eventsCount);

		final var servicePluginLocator = resourceMock.locator;

		// Service is up --> SONAR
		final var sonar = mock(SonarPluginResource.class);
		when(
						servicePluginLocator.getResource(ArgumentMatchers.anyString(), ArgumentMatchers.eq(ToolPlugin.class)))
				.thenReturn(sonar);
		when(servicePluginLocator.getResourceExpected(ArgumentMatchers.anyString(),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(sonar);
		when(sonar.checkSubscriptionStatus(ArgumentMatchers.anyInt(), ArgumentMatchers.anyString(),
				ArgumentMatchers.anyMap())).thenReturn(new SubscriptionStatusWithData());
		when(sonar.checkStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap())).thenReturn(true);

		// Service is down --> JIRA
		final var jira = mock(JiraPluginResource.class);
		when(servicePluginLocator.getResource(ArgumentMatchers.contains(":jira"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jira);
		when(servicePluginLocator.getResourceExpected(ArgumentMatchers.contains(":jira"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jira);
		when(jira.checkSubscriptionStatus(ArgumentMatchers.anyInt(), ArgumentMatchers.anyString(),
				ArgumentMatchers.anyMap())).thenReturn(new SubscriptionStatusWithData(false));

		// Service throw an exception --> JENKINS
		final var jenkins = mock(JenkinsPluginResource.class);
		when(servicePluginLocator.getResource(ArgumentMatchers.contains(":jenkins"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jenkins);
		when(servicePluginLocator.getResourceExpected(ArgumentMatchers.contains(":jenkins"),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jenkins);
		when(jenkins.checkSubscriptionStatus(ArgumentMatchers.anyInt(), ArgumentMatchers.anyString(),
				ArgumentMatchers.anyMap())).thenThrow(new TechnicalException("junit"));

		return eventsCount;
	}

	@Test
	void checkSubscriptionsStatusScheduler() throws Exception {
		mockApplicationContext();
		initSpringSecurityContext(DEFAULT_USER);
		final var mock = resourceMock;
		final var eventsCount = prepareSubscriptionsEvent();
		resource.checkSubscriptionsStatusScheduler();

		/*
		 * Expected changes for instance :<br> +1 : Jenkins DOWN, was UP <br> +1 : Jira 4 DOWN, was UP <br> +0 : Jira 6
		 * DOWN, was already DOWN <br> +x ... other services are discovered and UP<br> Expected changes for
		 * subscriptions :<br> +1 : Subscription MDA - JIRA4, DOWN, was UP<br> +1 : Subscription Jupiter - JIRA6 - DOWN,
		 * was UP<br> +1 : Subscription Jenkins - was UP<br> +x ... other services <br>
		 */
		var expectedCount = eventsCount; // Initial amount

		// All nodes changed [(1* nb services) + 1 (LDAP*2) + 1(Source*2)
		// +1(BT*2)] but Jira6 node
		final var nbServices = mock.findAll(newUriInfo(), null, "service", null, 0).getData().size();
		expectedCount += nbServices + nbServices + 1 + 1 - 1;
		Assertions.assertEquals(expectedCount, eventRepository.count());
	}

	/**
	 * The subscription check must run in its own transaction: a plug-in failure marks its transaction as rollback-only
	 * even though the exception is caught, which aborted the whole scheduled check when the transaction was shared.
	 * The tests of this class call an unproxied resource, so the isolation is asserted on the declaration itself.
	 */
	@Test
	void checkSubscriptionStatusIsolatedTransaction() throws Exception {
		final var method = NodeResource.class.getMethod("checkSubscriptionStatus", org.ligoj.app.model.Subscription.class, java.util.Map.class);
		final var transactional = method.getAnnotation(jakarta.transaction.Transactional.class);
		Assertions.assertNotNull(transactional);
		Assertions.assertEquals(jakarta.transaction.Transactional.TxType.REQUIRES_NEW, transactional.value());
	}

	@Test
	void checkSubscriptionStatusException() throws Exception {
		mockApplicationContext();
		final var mock = resourceMock;
		final var servicePluginLocator = resourceMock.locator;

		// data
		final var jiraNode = repository.findByName("JIRA 4");

		// The subscription throws an exception
		final var jenkins = mock(JenkinsPluginResource.class);
		when(
						servicePluginLocator.getResource(ArgumentMatchers.anyString(), ArgumentMatchers.eq(ToolPlugin.class)))
				.thenReturn(jenkins);
		when(servicePluginLocator.getResourceExpected(ArgumentMatchers.anyString(),
				ArgumentMatchers.eq(ToolPlugin.class))).thenReturn(jenkins);
		when(jenkins.checkSubscriptionStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap()))
				.thenThrow(new TechnicalException("junit"));

		// check status
		final var eventsCount = eventRepository.count();
		mock.checkSubscriptionStatus(jiraNode, NodeStatus.UP);

		// 1 subscription
		Assertions.assertEquals(eventsCount + 1, eventRepository.count());
	}

	@Test
	void getServices() {
		final var resources = resource.findAll(newUriInfo(), null, "service", null, -1).getData();
		Assertions.assertEquals(10, resources.size());
		final var service = resources.getFirst();
		Assertions.assertEquals(BugTrackerResource.SERVICE_KEY, service.getId());
		Assertions.assertEquals("Bug Tracker", service.getName());
		Assertions.assertNull(service.getRefined());
		Assertions.assertEquals(SubscriptionMode.LINK, service.getMode());
		Assertions.assertEquals("fa fa-bug", service.getUiClasses());

		final var service2 = resources.get(1);
		Assertions.assertEquals(BuildResource.SERVICE_KEY, service2.getId());
		Assertions.assertEquals("Build", service2.getName());
		Assertions.assertNull(service2.getRefined());
		Assertions.assertEquals(SubscriptionMode.LINK, service2.getMode());

		final var service3 = resources.get(2);
		Assertions.assertEquals(IdentityResource.SERVICE_KEY, service3.getId());
		Assertions.assertEquals("Identity management", service3.getName());
		Assertions.assertEquals("fa fa-key", service3.getUiClasses());
		Assertions.assertNull(service3.getRefined());
		Assertions.assertEquals(SubscriptionMode.CREATE, service3.getMode());

		final var service4 = resources.get(3);
		Assertions.assertEquals(KmResource.SERVICE_KEY, service4.getId());
		Assertions.assertNull(service4.getRefined());
		Assertions.assertEquals(SubscriptionMode.LINK, service4.getMode());

		final var service5 = resources.get(4);
		Assertions.assertEquals(KpiResource.SERVICE_KEY, service5.getId());
		Assertions.assertEquals("KPI Collection", service5.getName());
		Assertions.assertNull(service5.getRefined());
		Assertions.assertEquals(SubscriptionMode.LINK, service5.getMode());
	}

	@Test
	void update() {
		Assertions.assertNotNull(resource.findAll().get("service:bt:jira:6"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:6");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		resource.update(node);
		Assertions.assertTrue(repository.existsById("service:bt:jira:6"));
		final var nodeVo = resource.findAll().get("service:bt:jira:6");
		Assertions.assertNotNull(nodeVo);
		Assertions.assertEquals("Jira 7", nodeVo.getName());
		Assertions.assertEquals(SubscriptionMode.LINK, nodeVo.getMode());
		Assertions.assertEquals("service:bt:jira", nodeVo.getRefined().getId());
	}

	@Test
	void createOverflowMode() {
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:7");
		node.setMode(SubscriptionMode.CREATE);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(node));
	}

	@Test
	void createOverflowModeAll() {
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:7");
		node.setMode(SubscriptionMode.ALL);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(node));
	}

	@Test
	void createNoParameter() {
		Assertions.assertNull(resource.findAll().get("service:bt:jira:7"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:7");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		resource.create(node);
		Assertions.assertTrue(repository.existsById("service:bt:jira:7"));
		final var nodeVo = resource.findAll().get("service:bt:jira:7");
		Assertions.assertNotNull(nodeVo);
		Assertions.assertEquals("Jira 7", nodeVo.getName());
		Assertions.assertEquals(SubscriptionMode.LINK, nodeVo.getMode());
		Assertions.assertEquals("service:bt:jira", nodeVo.getRefined().getId());
	}

	@Test
	void create() {
		Assertions.assertNull(resource.findAll().get("service:bt:jira:some-7"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:some-7");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		final var value = new ParameterValueCreateVo();
		value.setParameter("service:bt:jira:password");
		value.setText("secret");
		node.setParameters(Collections.singletonList(value));
		resource.create(node);
		Assertions.assertTrue(repository.existsById("service:bt:jira:some-7"));
		final var nodeVo = resource.findAll().get("service:bt:jira:some-7");
		Assertions.assertNotNull(nodeVo);
		Assertions.assertEquals("Jira 7", nodeVo.getName());
		Assertions.assertEquals(SubscriptionMode.LINK, nodeVo.getMode());
		Assertions.assertEquals("service:bt:jira", nodeVo.getRefined().getId());
		Assertions.assertEquals("secret",
				parameterValueResource.getNodeParameters("service:bt:jira:some-7").get("service:bt:jira:password"));

		// Secured data
		Assertions.assertNotEquals("secret",
				parameterValueRepository.getParameterValues("service:bt:jira:some-7").getFirst().getData());
	}

	@Test
	void createOverrideParameter() {
		final var nodeParameter = new ParameterValue();
		nodeParameter.setParameter(parameterRepository.findOneExpected("service:bt:jira:url"));
		nodeParameter.setNode(repository.findOneExpected("service:bt:jira"));
		nodeParameter.setData("http://localhost");
		parameterValueRepository.saveAndFlush(nodeParameter);

		Assertions.assertNull(resource.findAll().get("service:bt:jira:some-7"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:some-7");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		final var value = new ParameterValueCreateVo();
		value.setParameter("service:bt:jira:url");
		value.setText("any");
		node.setParameters(Collections.singletonList(value));
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(node));
	}

	@Test
	void updateParameters() {
		Assertions.assertNull(resource.findAll().get("service:bt:jira:7"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:7");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");

		// This parameter would be untouched
		final var value = new ParameterValueCreateVo();
		value.setParameter("service:bt:jira:password");
		value.setText("secret");

		// This parameter would be deleted
		final var value3 = new ParameterValueCreateVo();
		value3.setParameter("service:bt:jira:user");
		value3.setText("secret3");

		// This parameter would be updated
		final var value4 = new ParameterValueCreateVo();
		value4.setParameter("service:bt:jira:url");
		value4.setText("http://localhost");

		// Initial node
		node.setParameters(Arrays.asList(value, value3, value4));
		resource.create(node);
		Assertions.assertTrue(repository.existsById("service:bt:jira:7"));

		// Don't touch the first secured parameter
		value.setUntouched(true);

		// Update another parameter
		value4.setText("http://remote");

		// Add a new parameter
		final var value2 = new ParameterValueCreateVo();
		value2.setParameter("service:bt:jira:jdbc-password");
		value2.setText("secret2");

		// Omit the parameter to delete (value3)
		node.setParameters(Arrays.asList(value, value2, value4));

		// Update the node: 1 untouched, 1 new, 1 added, 1 updated
		resource.update(node);

		final var parameters = parameterValueResource.getNodeParameters("service:bt:jira:7");
		Assertions.assertEquals("secret", parameters.get("service:bt:jira:password"));
		Assertions.assertEquals("http://remote", parameters.get("service:bt:jira:url"));
		Assertions.assertEquals("secret2", parameters.get("service:bt:jira:jdbc-password"));
		Assertions.assertEquals(3, parameters.size());
		final var parameterValues = parameterValueRepository.getParameterValues("service:bt:jira:7");
		Assertions.assertNotNull(parameterValues.getFirst().getData());
		Assertions.assertEquals("service:bt:jira:password", parameterValues.getFirst().getParameter().getId());
		Assertions.assertEquals("http://remote", parameters.get("service:bt:jira:url"));
		Assertions.assertEquals("http://remote", parameterValues.get(1).getData());
		Assertions.assertEquals("service:bt:jira:url", parameterValues.get(1).getParameter().getId());
		Assertions.assertNotNull(parameterValues.get(2).getData());
		Assertions.assertEquals("service:bt:jira:jdbc-password", parameterValues.get(2).getParameter().getId());
		Assertions.assertEquals(3, parameterValues.size());

		var nodeParameters = parameterValueResource.getNodeParameters("service:bt:jira:7", SubscriptionMode.LINK);
		Assertions.assertEquals(32, nodeParameters.size());
		Assertions.assertEquals("-secured-", nodeParameters.get(24).getText());
		Assertions.assertEquals("service:bt:jira:jdbc-password", nodeParameters.get(24).getParameter().getId());
		Assertions.assertTrue(nodeParameters.get(24).getParameter().isSecured());
		Assertions.assertEquals("-secured-", nodeParameters.get(27).getText());
		Assertions.assertEquals("service:bt:jira:password", nodeParameters.get(27).getParameter().getId());
		Assertions.assertTrue(nodeParameters.get(27).getParameter().isSecured());
		Assertions.assertEquals("http://remote", nodeParameters.get(30).getText());
		Assertions.assertEquals("service:bt:jira:url", nodeParameters.get(30).getParameter().getId());
		Assertions.assertFalse(nodeParameters.get(30).getParameter().isSecured());

		nodeParameters = parameterValueResource.getNodeParametersSecured("service:bt:jira:7", SubscriptionMode.LINK);
		Assertions.assertEquals(32, nodeParameters.size());
		Assertions.assertEquals("secret2", nodeParameters.get(24).getText());
		Assertions.assertEquals("secret", nodeParameters.get(27).getText());

		// Deleted secured (value3) is not set
		Assertions.assertNull(nodeParameters.get(31).getText());
		Assertions.assertEquals("service:bt:jira:user", nodeParameters.get(31).getParameter().getId());
		Assertions.assertTrue(nodeParameters.get(31).getParameter().isSecured());

		// A parameter flagged 'availableForNode=false' disappears from the listing
		parameterRepository.findOneExpected("service:bt:jira:url").setAvailableForNode(Boolean.FALSE);
		em.flush();
		em.clear();
		final var filtered = parameterValueResource.getNodeParameters("service:bt:jira:7", SubscriptionMode.LINK);
		Assertions.assertEquals(31, filtered.size());
		Assertions.assertTrue(filtered.stream().map(p -> p.getParameter().getId())
				.noneMatch("service:bt:jira:url"::equals));
	}

	@Test
	void updateUntouchedParameters() {
		Assertions.assertNull(resource.findAll().get("service:bt:jira:7"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:7");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");

		// This parameter would be untouched
		final var value = new ParameterValueCreateVo();
		value.setParameter("service:bt:jira:password");
		value.setText("secret");

		// Initial node
		node.setParameters(List.of(value));
		resource.create(node);
		Assertions.assertTrue(repository.existsById("service:bt:jira:7"));

		// Don't touch the first secured parameter
		node.setUntouchedParameters(true);

		// Update the node without providing parameters
		resource.update(node);

		final var parameters = parameterValueResource.getNodeParameters("service:bt:jira:7");
		Assertions.assertEquals("secret", parameters.get("service:bt:jira:password"));
		Assertions.assertEquals(1, parameters.size());
		final var parameterValues = parameterValueRepository.getParameterValues("service:bt:jira:7");
		Assertions.assertNotNull(parameterValues.getFirst().getData());
		Assertions.assertEquals("service:bt:jira:password", parameterValues.getFirst().getParameter().getId());
		Assertions.assertEquals(1, parameterValues.size());
	}

	/**
	 * The relationship is valid regarding the syntax, but the parent does not exist.
	 */
	@Test
	void createNotExistRefined() {
		Assertions.assertNull(resource.findAll().get("service:bt:some:instance"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:some:instance");
		node.setName("Any");
		node.setNode("service:bt:some");
		Assertions.assertThrows(BusinessException.class, () -> resource.create(node));
	}

	/**
	 * The relationship is not valid regarding the identifier syntax.
	 */
	@Test
	void createNotInvalidRefined() {
		Assertions.assertNull(resource.findAll().get("service:bt:jira:7"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:7");
		node.setName("Any");
		node.setNode("service:build:jenkins");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(node));
	}

	/**
	 * The identifier does not match to a service.
	 */
	@Test
	void createNotInvalidRoot() {
		Assertions.assertNull(resource.findAll().get("service:bt:jira:7"));
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:7");
		node.setName("Any");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(node));
	}

	@Test
	void findAllNoSecuredValue() {
		// The cached nodes are shared with any user: the secured values are never part of them
		final var nodes = resource.findAll();
		Assertions.assertFalse(nodes.get("service:bt:jira:4").getParameters().containsKey("service:bt:jira:jdbc-password"));
		final var jira6 = nodes.get("service:bt:jira:6").getParameters();
		Assertions.assertFalse(jira6.containsKey("service:bt:jira:password"));
		Assertions.assertTrue(jira6.containsKey("service:bt:jira:url"));
	}

	@Test
	void createRootNotAdmin() {
		// Only an administrator can create a root node: there is no parent to check the delegation against
		initSpringSecurityContext("user1");
		final var node = new NodeEditionVo();
		node.setId("service:other");
		node.setName("Other");
		node.setMode(SubscriptionMode.ALL);
		Assertions.assertThrows(BusinessException.class, () -> resource.create(node));
		Assertions.assertFalse(repository.existsById("service:other"));
	}

	@Test
	void createExisting() {
		// A creation never overwrites an existing node, root or not
		final var name = repository.findOneExpected("service:bt").getName();
		final var root = new NodeEditionVo();
		root.setId("service:bt");
		root.setName("Overwritten");
		root.setMode(SubscriptionMode.NONE);
		MatcherUtil.assertThrows(Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(root)), "id",
				"already-exist");
		final var instance = new NodeEditionVo();
		instance.setId("service:bt:jira:6");
		instance.setName("Overwritten");
		instance.setNode("service:bt:jira");
		instance.setMode(SubscriptionMode.NONE);
		MatcherUtil.assertThrows(Assertions.assertThrows(ValidationJsonException.class, () -> resource.create(instance)), "id",
				"already-exist");
		em.clear();
		Assertions.assertEquals(name, repository.findOneExpected("service:bt").getName());
	}

	@Test
	void createRootAllMode() {
		newNode(SubscriptionMode.ALL);
	}

	@Test
	void createOnParentAllMode() {
		newNode(SubscriptionMode.ALL);
		newSubNode(SubscriptionMode.NONE);
	}

	@Test
	void createOnParentSameMode() {
		newNode(SubscriptionMode.CREATE);
		newSubNode(SubscriptionMode.CREATE);
	}

	@Test
	void createOnParentGreaterMode() {
		newNode(SubscriptionMode.ALL);
		newSubNode(SubscriptionMode.CREATE);
	}

	@Test
	void createNoneOnParent() {
		newNode(SubscriptionMode.CREATE);
		newSubNode(SubscriptionMode.NONE);
	}

	/**
	 * Cannot create a sub node of a parent node having different subscription mode different from "ALL".
	 */
	@Test
	void createOnParentDifferentMode() {
		newNode(SubscriptionMode.CREATE);
		Assertions.assertThrows(ValidationJsonException.class, () -> newSubNode(SubscriptionMode.LINK));
	}

	/**
	 * Cannot create a sub node of a parent node having subscription mode "NONE".
	 */
	@Test
	void createOnParentDifferentMode2() {
		newNode(SubscriptionMode.NONE);
		Assertions.assertThrows(ValidationJsonException.class, () -> newSubNode(SubscriptionMode.CREATE));
	}

	/**
	 * Create a sub node of a parent node having subscription mode "NONE".
	 */
	@Test
	void createOnParentNoneMode() {
		newNode(SubscriptionMode.NONE);
		newSubNode(SubscriptionMode.NONE);
	}

	/**
	 * A LINK node widened to ALL keeps serving its LINK subscriptions.
	 */
	@Test
	void updateModeLinkToAll() {
		newNode(SubscriptionMode.ALL);
		newSubNode(SubscriptionMode.LINK);
		Assertions.assertEquals(SubscriptionMode.ALL, updateSubNode(SubscriptionMode.ALL));
	}

	@Test
	void updateModeCreateToAll() {
		newNode(SubscriptionMode.ALL);
		newSubNode(SubscriptionMode.CREATE);
		Assertions.assertEquals(SubscriptionMode.ALL, updateSubNode(SubscriptionMode.ALL));
	}

	@Test
	void updateModeUnchanged() {
		newNode(SubscriptionMode.ALL);
		newSubNode(SubscriptionMode.NONE);
		Assertions.assertEquals(SubscriptionMode.NONE, updateSubNode(SubscriptionMode.NONE));
	}

	/**
	 * Any other mode change would break the subscriptions created on the node.
	 */
	@ParameterizedTest
	@CsvSource({ "ALL,LINK", "ALL,CREATE", "ALL,NONE", "LINK,CREATE", "LINK,NONE", "CREATE,LINK", "CREATE,NONE", "NONE,ALL",
			"NONE,LINK" })
	void updateModeRefused(final SubscriptionMode from, final SubscriptionMode to) {
		newNode(SubscriptionMode.ALL);
		newSubNode(from);
		MatcherUtil.assertThrows(Assertions.assertThrows(ValidationJsonException.class, () -> updateSubNode(to)), "mode",
				"invalid-mode-transition");
		Assertions.assertEquals(from, repository.findOneExpected("service:some:tool").getMode());
	}

	/**
	 * The mode of the parent still bounds the widened node.
	 */
	@Test
	void updateModeToAllOverflowParent() {
		newNode(SubscriptionMode.LINK);
		newSubNode(SubscriptionMode.LINK);
		MatcherUtil.assertThrows(Assertions.assertThrows(ValidationJsonException.class, () -> updateSubNode(SubscriptionMode.ALL)),
				"mode", "invalid-mode");
	}

	/**
	 * A CREATE node widened to ALL keeps its values of the CREATE parameters, inherited by its CREATE subscriptions.
	 */
	@Test
	void updateModeCreateToAllKeepsValues() {
		repository.findOneExpected("service:id:ldap").setMode(SubscriptionMode.ALL);
		final var node = new NodeEditionVo();
		node.setId("service:id:ldap:other");
		node.setMode(SubscriptionMode.CREATE);
		node.setName("Other LDAP");
		node.setNode("service:id:ldap");
		final var ou = new ParameterValueCreateVo();
		ou.setParameter("service:id:ou");
		ou.setText("ou-value");
		node.setParameters(List.of(ou));
		resource.create(node);

		node.setMode(SubscriptionMode.ALL);
		resource.update(node);
		Assertions.assertEquals(SubscriptionMode.ALL, repository.findOneExpected("service:id:ldap:other").getMode());
		Assertions.assertEquals("ou-value", parameterValueResource.getNodeParameters("service:id:ldap:other").get("service:id:ou"));
	}

	private SubscriptionMode updateSubNode(final SubscriptionMode mode) {
		final var node = new NodeEditionVo();
		node.setId("service:some:tool");
		node.setMode(mode);
		node.setName("New Tool");
		node.setNode("service:some");
		resource.update(node);
		return repository.findOneExpected("service:some:tool").getMode();
	}

	private void newNode(final SubscriptionMode mode) {
		Assertions.assertNull(resource.findAll().get("service:some"));
		final var node = new NodeEditionVo();
		node.setId("service:some");
		node.setName("New Service");
		node.setMode(mode);
		resource.create(node);
		Assertions.assertTrue(repository.existsById("service:some"));
		final var nodeVo = resource.findAll().get("service:some");
		Assertions.assertNotNull(nodeVo);
		Assertions.assertEquals("New Service", nodeVo.getName());
		Assertions.assertFalse(nodeVo.isRefining());
	}

	private void newSubNode(SubscriptionMode mode) {
		final var node2 = new NodeEditionVo();
		node2.setId("service:some:tool");
		node2.setMode(mode);
		node2.setName("New Tool");
		node2.setNode("service:some");
		resource.create(node2);
		final var nodeVo2 = resource.findAll().get("service:some:tool");
		Assertions.assertNotNull(nodeVo2);
		Assertions.assertEquals("New Tool", nodeVo2.getName());
		Assertions.assertTrue(nodeVo2.isRefining());
	}

	@Test
	void deleteNotExist() {
		Assertions.assertThrows(BusinessException.class, () -> resource.delete("service:bt:jira:any"));
	}

	@Test
	void deleteNotVisible() {
		initSpringSecurityContext("any");
		Assertions.assertThrows(BusinessException.class, this::delete);
	}

	@Test
	void deleteHasSubscription() {
		Assertions.assertTrue(repository.existsById("service:bt:jira:6"));
		em.clear();
		Assertions.assertThrows(BusinessException.class, () -> resource.delete("service:bt:jira:6"));
	}

	@Test
	void delete() throws Exception {
		Assertions.assertTrue(repository.existsById("service:bt:jira:6"));
		subscriptionRepository.findAllBy("node.id", "service:bt:jira:6").forEach(s -> {
			eventRepository.deleteAllBy("subscription.id", s.getId());
			parameterValueRepository.deleteAllBy("subscription.id", s.getId());
			em.remove(s);
		});
		em.flush();
		em.clear();
		resource.delete("service:bt:jira:6");
		Assertions.assertFalse(repository.existsById("service:bt:jira:6"));
	}

	@Test
	void findAllByParent() {
		final var resources = resource.findAll(newUriInfo(), null, BugTrackerResource.SERVICE_KEY, null, -1).getData();
		Assertions.assertEquals(1, resources.size());
		final var service = resources.getFirst();
		Assertions.assertEquals("service:bt:jira", service.getId());
		Assertions.assertEquals("JIRA", service.getName());
		Assertions.assertEquals("service:bt", service.getRefined().getId());
		Assertions.assertNull(service.getUiClasses());
	}

	@Test
	void findAllByDepth() {
		final var newUriInfo = newUriInfo();
		newUriInfo.getQueryParameters().putSingle("length", "100");

		// Service only
		Assertions.assertEquals(10, resource.findAll(newUriInfo, null, null, null, 0).getData().size());

		// Tools + Services only
		Assertions.assertEquals(21, resource.findAll(newUriInfo, null, null, null, 1).getData().size());

		// No limit: Instances + Services + instances
		Assertions.assertEquals(33, resource.findAll(newUriInfo, null, null, null, 2).getData().size());
	}

	@Test
	void findAllByParentFilterModeCreate() {
		final var resources = resource.findAll(newUriInfo(), null, LdapPluginResource.KEY, SubscriptionMode.CREATE, -1)
				.getData();
		Assertions.assertEquals(1, resources.size());
		final var service = resources.getFirst();
		Assertions.assertEquals("service:id:ldap:dig", service.getId());
		Assertions.assertEquals("OpenLDAP", service.getName());
		Assertions.assertEquals("service:id:ldap", service.getRefined().getId());

		// This node accepts creation
		Assertions.assertEquals(SubscriptionMode.CREATE, service.getMode());
	}

	@Test
	void findAllByParentFilterModeLinkAcceptNoCreate() {
		final var resources = resource
				.findAll(newUriInfo(), null, BugTrackerResource.SERVICE_KEY, SubscriptionMode.CREATE, 0).getData();
		Assertions.assertEquals(0, resources.size());
	}

	@Test
	void findAllByParentFilterModeLinkStrict() {
		final var resources = resource
				.findAll(newUriInfo(), null, BugTrackerResource.SERVICE_KEY, SubscriptionMode.LINK, 2).getData();
		Assertions.assertEquals(1, resources.size());
		final var service = resources.getFirst();
		Assertions.assertEquals("service:bt:jira", service.getId());
		Assertions.assertEquals("JIRA", service.getName());
		Assertions.assertEquals("service:bt", service.getRefined().getId());
		Assertions.assertNull(service.getUiClasses());
	}

	@Test
	void findAllByParentFilterModeAkkAcceptLink() {
		final var resources = resource.findAll(newUriInfo(), null, "service:scm:git", SubscriptionMode.LINK, -1)
				.getData();
		Assertions.assertEquals(1, resources.size());
		final var service = resources.getFirst();
		Assertions.assertEquals("service:scm:git:dig", service.getId());
		Assertions.assertEquals("git DIG", service.getName());
		Assertions.assertEquals("service:scm:git", service.getRefined().getId());
		Assertions.assertEquals("fab fa-git", service.getUiClasses());
	}

	@Test
	void findAllByParentCreateMode() {
		final var resources = resource.findAll(newUriInfo(), null, LdapPluginResource.KEY, null, -1).getData();
		Assertions.assertEquals(1, resources.size());
		final var service = resources.getFirst();
		Assertions.assertEquals("service:id:ldap:dig", service.getId());
		Assertions.assertEquals("OpenLDAP", service.getName());
		Assertions.assertEquals("service:id:ldap", service.getRefined().getId());

		// This node accepts creation
		Assertions.assertEquals(SubscriptionMode.CREATE, service.getMode());
	}

	@Test
	void findAllByParentMultiple() {
		final var resources = resource.findAll(newUriInfo(), null, JiraBaseResource.KEY, null, -1).getData();
		Assertions.assertEquals(2, resources.size());
		Assertions.assertEquals("service:bt:jira:4", resources.getFirst().getId());
		Assertions.assertEquals("service:bt:jira:6", resources.get(1).getId());
	}

	@Test
	void getNodeStatus() {
		final var nodes = resource.getNodeStatus();
		Assertions.assertEquals(2, nodes.size());
		Assertions.assertTrue(
				nodes.getFirst().getNode().getId().endsWith("build") && NodeStatus.UP.name().equals(nodes.getFirst().getValue())
						|| NodeStatus.DOWN.name().equals(nodes.getFirst().getValue()));
		Assertions.assertTrue(
				nodes.get(1).getNode().getId().endsWith("build") && NodeStatus.UP.name().equals(nodes.get(1).getValue())
						|| NodeStatus.DOWN.name().equals(nodes.get(1).getValue()));
		Assertions.assertEquals(EventType.STATUS, nodes.getFirst().getType());
	}

	@Test
	void nodeStatus() {
		// Simple test: used to cover enum methods.
		Assertions.assertEquals(NodeStatus.UP, NodeStatus.valueOf("UP"));
		Assertions.assertEquals(2, NodeStatus.values().length);
	}

	@Test
	void getNodeStatistics() {
		final var nodes = resource.getNodeStatistics();
		// +2 Since there are 2 nodes for JIRA and 2 for the source
		Assertions.assertEquals(resource.findAll(newUriInfo(), null, "service", null, 0).getData().size() + 2,
				nodes.size());
	}

	@Test
	void getNodeStatisticsVisibility() {
		// A user seeing only the JIRA nodes
		final var delegate = new DelegateNode();
		delegate.setNode("service:bt:jira");
		delegate.setReceiver("user-jira");
		em.persist(delegate);
		em.flush();

		// The last event of each subscription
		final var lastEvents = eventRepository.findAll().stream().filter(e -> e.getSubscription() != null)
				.collect(Collectors.toMap(e -> e.getSubscription().getId(), e -> e,
						(a, b) -> a.getId() > b.getId() ? a : b));

		var partial = false;
		for (final var user : List.of(DEFAULT_USER, "user-jira", "any")) {
			initSpringSecurityContext(user);

			// The reference: the visibility checked per subscription row, then counted
			final var expected = new HashMap<String, Map<String, Long>>();
			for (final var subscription : subscriptionRepository.findAll()) {
				final var node = subscription.getNode().getId();
				if (repository.findOneVisible(node, user) != null) {
					final var values = expected.computeIfAbsent(node, _ -> new HashMap<>());
					values.merge("total", 1L, Long::sum);
					final var last = lastEvents.get(subscription.getId());
					if (last != null) {
						values.merge(last.getValue(), 1L, Long::sum);
					}
				}
			}
			final var actual = resource.getNodeStatistics().stream()
					.collect(Collectors.toMap(NodeStatisticsVo::getNode, NodeStatisticsVo::getValues));
			Assertions.assertEquals(expected, actual, user);
			partial |= !actual.isEmpty() && actual.keySet().stream().allMatch(n -> n.startsWith("service:bt:jira"));
		}
		Assertions.assertTrue(partial);
	}

	@Test
	void findSubscriptionsWithParams() {
		final var result = resource.findSubscriptionsWithParams("service:bt:jira:4");
		Assertions.assertEquals(1, result.size());
		Assertions.assertEquals(2, result.values().iterator().next().size());
	}

	@Test
	void findAll() {
		final var result = resource.findAll();
		Assertions.assertTrue(result.size() > 30);
		// Check SonarQube
		Assertions.assertEquals("service:kpi:sonar", result.get("service:kpi:sonar").getId());
		Assertions.assertEquals("SonarQube", result.get("service:kpi:sonar").getName());
		Assertions.assertEquals("service:kpi", result.get("service:kpi:sonar").getRefined().getId());
		Assertions.assertEquals("KPI Collection", result.get("service:kpi:sonar").getRefined().getName());

		// Check JIRA
		Assertions.assertEquals("service:bt:jira:6", result.get("service:bt:jira:6").getId());
		Assertions.assertEquals("JIRA 6", result.get("service:bt:jira:6").getName());
		// Only the unsecured parameter value, the 6 others are secured
		Assertions.assertEquals(1, result.get("service:bt:jira:6").getParameters().size());
		Assertions.assertEquals("service:bt:jira", result.get("service:bt:jira:6").getRefined().getId());
		Assertions.assertEquals("JIRA", result.get("service:bt:jira:6").getRefined().getName());
		Assertions.assertEquals("service:bt", result.get("service:bt:jira:6").getRefined().getRefined().getId());
		Assertions.assertEquals("Bug Tracker", result.get("service:bt:jira:6").getRefined().getRefined().getName());
		Assertions.assertEquals("functional", result.get("service:bt:jira:6").getRefined().getRefined().getTag());
		Assertions.assertEquals("fa fa-suitcase",
				result.get("service:bt:jira:6").getRefined().getRefined().getTagUiClasses());
	}

	private UriInfo newFindAllParameters() {
		final var uriInfo = newUriInfo();
		uriInfo.getQueryParameters().add("draw", "1");
		uriInfo.getQueryParameters().add("length", "10");
		uriInfo.getQueryParameters().add("columns[0][data]", "name");
		uriInfo.getQueryParameters().add("order[0][column]", "0");
		uriInfo.getQueryParameters().add("order[0][dir]", "asc");
		return uriInfo;
	}

	@Test
	void findAllCriteria() {
		final var result = resource.findAll(newFindAllParameters(), "sonar", null, null, -1).getData();
		Assertions.assertEquals(2, result.size());
		// Check SonarQube
		Assertions.assertEquals("service:kpi:sonar", result.getFirst().getId());
		Assertions.assertEquals("SonarQube", result.getFirst().getName());
		Assertions.assertEquals("service:kpi", result.getFirst().getRefined().getId());
		Assertions.assertEquals("KPI Collection", result.getFirst().getRefined().getName());

		Assertions.assertEquals("service:kpi:sonar:bpr", result.get(1).getId());
		Assertions.assertEquals("SonarQube DIG", result.get(1).getName());
	}

	@Test
	void findAllNoCriteria() {
		final var findAll = resource.findAll(newFindAllParameters(), null, null, null, 2);
		final var result = findAll.getData();
		Assertions.assertEquals(10, result.size());
		Assertions.assertTrue(findAll.getRecordsTotal() > 30);
		Assertions.assertEquals("service:bt", result.getFirst().getId());
		Assertions.assertEquals("Bug Tracker", result.getFirst().getName());
	}

	@Test
	void toVoLightDisabled() {
		final var entity = new Node();
		entity.setId("disabled:node");
		final var locator = mock(ServicePluginLocator.class);
		Assertions.assertFalse(NodeHelper.toVoLight(entity, locator).getEnabled());
	}

	@Test
	void toVoLightEnabled() {
		final var entity = new Node();
		entity.setId("enabled:node");
		final var locator = mock(ServicePluginLocator.class);
		doReturn(true).when(locator).isEnabled("enabled:node");
		Assertions.assertTrue(NodeHelper.toVoLight(entity, locator).getEnabled());
	}

	@Test
	void findByIdExpected() {
		Assertions.assertEquals("service:kpi:sonar", resource.findById("service:kpi:sonar").getId());
	}

	@Test
	void findByIdExpectedNotExists() {
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.findById("service:any"));
	}

	@Test
	void findByIdExpectedNoDelegate() {
		initSpringSecurityContext("any");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.findById("service:kpi:sonar"));
	}

	@Test
	void findByIdExpectedNoValidDelegate() {
		initSpringSecurityContext("user1");
		Assertions.assertThrows(ValidationJsonException.class, () -> resource.findById("service:kpi:sonar"));
	}

	@Test
	void findByIdExpectedSubNodes() {
		initSpringSecurityContext("user1");
		Assertions.assertEquals("service:build:jenkins:bpr", resource.findById("service:build:jenkins:bpr").getId());
		Assertions.assertEquals("service:build:jenkins", resource.findById("service:build:jenkins").getId());
	}

	@Test
	void findByIdInternal() {
		initSpringSecurityContext("any");
		Assertions.assertEquals("service:build:jenkins:bpr",
				resource.findByIdInternal("service:build:jenkins:bpr").getId());
		Assertions.assertEquals("service:build:jenkins", resource.findByIdInternal("service:build:jenkins").getId());
	}

	@Test
	void findByIdInternalNotExists() {
		Assertions.assertThrows(JpaObjectRetrievalFailureException.class, () -> resource.findByIdInternal("any"));
	}

	@Test
	void deleteTasks() {
		final var sampleResource = registerSingleton("taskSampleResource",
				applicationContext.getAutowireCapableBeanFactory().createBean(TaskSampleNodeResource.class));

		try {
			final var entity = sampleResource.startTask("service:bt:jira:4", task -> task.setData("init"));
			Assertions.assertEquals("service:bt:jira:4",
					taskSampleRepository.findNotFinishedByLocked("service:bt:jira:4").getLocked().getId());

			Assertions.assertThrows(BusinessException.class, () -> sampleResource.startTask("service:bt:jira:4", task -> task.setData("init")));

			sampleResource.endTask("service:bt:jira:4", false);
			taskSampleRepository.saveAndFlush(entity);
			Assertions.assertNull(taskSampleRepository.findNotFinishedByLocked("service:bt:jira:4"));
			em.flush();
			em.clear();
			Assertions.assertEquals(1, taskSampleRepository.count());
			resource.deleteTasks(sampleResource, "service:bt:jira:4");
			Assertions.assertNull(taskSampleRepository.findNotFinishedByLocked("service:bt:jira:4"));
			Assertions.assertEquals(0, taskSampleRepository.count());
		} finally {
			destroySingleton("taskSampleResource");
		}
	}

	private NodeStatus findStatus(final java.util.List<NodeVo> data, final String id) {
		return data.stream().filter(n -> id.equals(n.getId())).findFirst().orElseThrow().getStatus();
	}

	@Test
	void findAllWithLastStatus() {
		initSpringSecurityContext(DEFAULT_USER);
		final var data = resource.findAll(newUriInfo(), null, null, null, -1, true).getData();
		// Instances with a STATUS event in the fixture surface their last known status.
		Assertions.assertEquals(NodeStatus.DOWN, findStatus(data, "service:bt:jira:6"));
		Assertions.assertEquals(NodeStatus.UP, findStatus(data, "service:bt:jira:4"));
		// A node without any status event has a null status.
		Assertions.assertNull(findStatus(data, "service:bt:jira"));
	}

	@Test
	void findAllWithoutStatus() {
		initSpringSecurityContext(DEFAULT_USER);
		// status=false (explicit) → the field stays null even when events exist.
		final var data = resource.findAll(newUriInfo(), null, null, null, -1, false).getData();
		Assertions.assertNull(findStatus(data, "service:bt:jira:6"));
	}

	@Test
	void findAllStatusOverloadDefaultsFalse() {
		initSpringSecurityContext(DEFAULT_USER);
		// 5-arg overload → no status resolution.
		final var data = resource.findAll(newUriInfo(), null, null, null, -1).getData();
		Assertions.assertNull(findStatus(data, "service:bt:jira:6"));
	}

	@Test
	void findAllStatusEmpty() {
		initSpringSecurityContext(DEFAULT_USER);
		// No node matches → toLastStatuses short-circuits on the empty page.
		Assertions.assertTrue(resource.findAll(newUriInfo(), "zzz-no-such-node", null, null, -1, true).getData().isEmpty());
	}

	@Test
	void findAllStatusUnparsable() {
		initSpringSecurityContext(DEFAULT_USER);
		// A STATUS event whose value is not a NodeStatus is ignored (parse catch branch).
		final var event = new Event();
		event.setNode(repository.findOneExpected("service:bt:jira:6"));
		event.setType(EventType.STATUS);
		event.setValue("NOT_A_STATUS");
		event.setDate(java.time.Instant.now());
		em.persist(event);
		em.flush();
		final var data = resource.findAll(newUriInfo(), null, null, null, -1, true).getData();
		Assertions.assertNull(findStatus(data, "service:bt:jira:6"));
	}

	private static final String SONAR = "service:kpi:sonar:bpr";

	private static final String JENKINS = "service:build:jenkins:bpr";

	private static final Instant EXPIRY = Instant.parse("2026-11-30T00:00:00Z");

	private ToolPlugin toolMock(final String node) {
		return resourceMock.locator.getResourceExpected(node, ToolPlugin.class);
	}

	private void setManualExpiry(final String node, final Instant expiry) {
		final var entity = repository.findOneExpected(node);
		entity.setCredentialExpiry(expiry);
		entity.setCredentialExpirySource(CredentialExpirySource.MANUAL);
		repository.saveAndFlush(entity);
	}

	private Node reload(final String node) {
		em.flush();
		em.clear();
		return repository.findOneExpected(node);
	}

	@Test
	void checkNodeStatusCredentialExpiryDetected() throws Exception {
		mockApplicationContext();
		prepareEvent();
		when(toolMock(SONAR).getCredentialExpiry(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap()))
				.thenReturn(EXPIRY);

		Assertions.assertEquals(NodeStatus.UP, resourceMock.checkNodeStatus(SONAR));
		final var node = reload(SONAR);
		Assertions.assertEquals(EXPIRY, node.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.DETECTED, node.getCredentialExpirySource());
	}

	@Test
	void checkNodeStatusCredentialNeverExpires() throws Exception {
		mockApplicationContext();
		prepareEvent();
		setManualExpiry(SONAR, EXPIRY);
		when(toolMock(SONAR).getCredentialExpiry(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap()))
				.thenReturn(Instant.MAX);

		resourceMock.checkNodeStatus(SONAR);
		final var node = reload(SONAR);
		Assertions.assertNull(node.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.DETECTED, node.getCredentialExpirySource());
	}

	@Test
	void checkNodeStatusCredentialExpiryUnknownKeepsManual() throws Exception {
		mockApplicationContext();
		prepareEvent();
		setManualExpiry(SONAR, EXPIRY);
		// The default mock answer of getCredentialExpiry is null: unknown

		resourceMock.checkNodeStatus(SONAR);
		final var node = reload(SONAR);
		Assertions.assertEquals(EXPIRY, node.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.MANUAL, node.getCredentialExpirySource());
	}

	@Test
	void checkNodeStatusCredentialExpiryNoLongerDetected() throws Exception {
		mockApplicationContext();
		prepareEvent();
		// Detected earlier, but the tool no longer tells, such as a rotated token unable to read itself: the date is
		// kept and becomes editable, so an administrator can fix a stale one
		repository.updateCredentialExpiry(SONAR, EXPIRY, CredentialExpirySource.DETECTED);
		reload(SONAR);

		Assertions.assertEquals(NodeStatus.UP, resourceMock.checkNodeStatus(SONAR));
		var node = reload(SONAR);
		Assertions.assertEquals(EXPIRY, node.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.MANUAL, node.getCredentialExpirySource());

		// "Never expires" detected earlier: nothing known anymore
		repository.updateCredentialExpiry(SONAR, null, CredentialExpirySource.DETECTED);
		reload(SONAR);
		resourceMock.checkNodeStatus(SONAR);
		node = reload(SONAR);
		Assertions.assertNull(node.getCredentialExpiry());
		Assertions.assertNull(node.getCredentialExpirySource());
	}

	@Test
	void checkNodeStatusCredentialExpiryFailureKeepsManual() throws Exception {
		mockApplicationContext();
		prepareEvent();
		setManualExpiry(SONAR, EXPIRY);
		when(toolMock(SONAR).getCredentialExpiry(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap()))
				.thenThrow(new TechnicalException("junit"));

		// The status stays UP, the manual expiry is kept
		Assertions.assertEquals(NodeStatus.UP, resourceMock.checkNodeStatus(SONAR));
		final var node = reload(SONAR);
		Assertions.assertEquals(EXPIRY, node.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.MANUAL, node.getCredentialExpirySource());
	}

	@Test
	void checkNodeStatusDownSkipsExpiry() throws Exception {
		mockApplicationContext();
		prepareEvent();

		Assertions.assertEquals(NodeStatus.DOWN, resourceMock.checkNodeStatus(JENKINS));
		org.mockito.Mockito.verify(toolMock(JENKINS), org.mockito.Mockito.never())
				.getCredentialExpiry(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap());
	}

	@Test
	void checkNodesStatusStoresEveryExpiry() throws Exception {
		mockApplicationContext();
		prepareEvent();
		// Both tools UP with a detected expiry: the persistence context is cleared between the two nodes.
		// prepareEvent() stubbed the Jenkins status to throw: re-stub without calling it. The mock is read first, a
		// call to the locator mock inside doReturn().when() would interrupt the stubbing.
		final var jenkins = toolMock(JENKINS);
		org.mockito.Mockito.doReturn(true).when(jenkins).checkStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap());
		when(jenkins.getCredentialExpiry(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap()))
				.thenReturn(EXPIRY.plus(1, ChronoUnit.DAYS));
		when(toolMock(SONAR).getCredentialExpiry(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap()))
				.thenReturn(EXPIRY);

		resourceMock.checkNodesStatus();
		Assertions.assertEquals(EXPIRY, reload(SONAR).getCredentialExpiry());
		Assertions.assertEquals(EXPIRY.plus(1, ChronoUnit.DAYS), reload(JENKINS).getCredentialExpiry());
	}

	@Test
	void checkNodeStatusVersionDetected() throws Exception {
		mockApplicationContext();
		prepareEvent();
		when(toolMock(SONAR).getVersion(ArgumentMatchers.anyMap())).thenReturn(" 10.4.1 ");

		Assertions.assertEquals(NodeStatus.UP, resourceMock.checkNodeStatus(SONAR));
		Assertions.assertEquals("10.4.1", reload(SONAR).getVersion());

		// The same version again: nothing new to store
		resourceMock.checkNodeStatus(SONAR);
		Assertions.assertEquals("10.4.1", reload(SONAR).getVersion());
	}

	@Test
	void checkNodeStatusVersionUnknownKept() throws Exception {
		mockApplicationContext();
		prepareEvent();
		repository.updateVersion(SONAR, "10.4.1");
		reload(SONAR);
		// A blank version is unknown, like the default mock answer
		when(toolMock(SONAR).getVersion(ArgumentMatchers.anyMap())).thenReturn(" ");

		resourceMock.checkNodeStatus(SONAR);
		Assertions.assertEquals("10.4.1", reload(SONAR).getVersion());
	}

	@Test
	void checkNodeStatusVersionFailureKept() throws Exception {
		mockApplicationContext();
		prepareEvent();
		repository.updateVersion(SONAR, "10.4.1");
		reload(SONAR);
		when(toolMock(SONAR).getVersion(ArgumentMatchers.anyMap())).thenThrow(new TechnicalException("junit"));

		// The status stays UP, the last known version is kept
		Assertions.assertEquals(NodeStatus.UP, resourceMock.checkNodeStatus(SONAR));
		Assertions.assertEquals("10.4.1", reload(SONAR).getVersion());
	}

	@Test
	void checkNodeStatusVersionTruncated() throws Exception {
		mockApplicationContext();
		prepareEvent();
		// Such as an HTML page returned by a proxy
		when(toolMock(SONAR).getVersion(ArgumentMatchers.anyMap())).thenReturn("1".repeat(Node.VERSION_LENGTH + 10));

		resourceMock.checkNodeStatus(SONAR);
		Assertions.assertEquals("1".repeat(Node.VERSION_LENGTH), reload(SONAR).getVersion());
	}

	@Test
	void checkNodeStatusDownSkipsVersion() throws Exception {
		mockApplicationContext();
		prepareEvent();

		Assertions.assertEquals(NodeStatus.DOWN, resourceMock.checkNodeStatus(JENKINS));
		org.mockito.Mockito.verify(toolMock(JENKINS), org.mockito.Mockito.never()).getVersion(ArgumentMatchers.anyMap());
	}

	@Test
	void findAllVersion() {
		repository.updateVersion("service:bt:jira:6", "9.12.0");
		repository.updateLastVersion("service:bt:jira", "10.3.1");
		reload("service:bt:jira:6");
		initSpringSecurityContext(DEFAULT_USER);

		Assertions.assertEquals("9.12.0", resource.findById("service:bt:jira:6").getVersion());
		final var instance = resource.findAll(newUriInfo(), "jira", null, null, -1).getData().stream()
				.filter(n -> n.getId().equals("service:bt:jira:6")).findFirst().orElseThrow();
		Assertions.assertEquals("9.12.0", instance.getVersion());
		// The latest version of its tool, to compare with
		Assertions.assertEquals("10.3.1", instance.getRefined().getLastVersion());
	}

	private static final String SONAR_TOOL = "service:kpi:sonar";

	@Test
	void checkNodesStatusLastVersion() throws Exception {
		mockApplicationContext();
		prepareEvent();
		when(toolMock(SONAR_TOOL).getLastVersion()).thenReturn(" 10.5 ");
		when(toolMock("service:bt:jira").getLastVersion()).thenReturn("10.3.1");

		resourceMock.checkNodesStatus();
		Assertions.assertEquals("10.5", reload(SONAR_TOOL).getLastVersion());
		// Whatever the status of its instances, once for a tool having several instances
		Assertions.assertEquals("10.3.1", reload("service:bt:jira").getLastVersion());
		verify(toolMock("service:bt:jira")).getLastVersion();
		// An instance has no latest version of its own
		Assertions.assertNull(reload(SONAR).getLastVersion());
	}

	@Test
	void checkNodesStatusLastVersionUnknownKept() throws Exception {
		mockApplicationContext();
		prepareEvent();
		repository.updateLastVersion(SONAR_TOOL, "10.4");
		repository.updateLastVersion("service:bt:jira", "10.3.1");
		reload(SONAR_TOOL);
		// Unknown, like the default mock answer, or failed: the last known one is kept
		when(toolMock("service:bt:jira").getLastVersion()).thenThrow(new TechnicalException("junit"));

		resourceMock.checkNodesStatus();
		Assertions.assertEquals("10.4", reload(SONAR_TOOL).getLastVersion());
		Assertions.assertEquals("10.3.1", reload("service:bt:jira").getLastVersion());

		// The same version again: nothing new to store
		when(toolMock(SONAR_TOOL).getLastVersion()).thenReturn("10.4");
		resourceMock.checkNodesStatus();
		Assertions.assertEquals("10.4", reload(SONAR_TOOL).getLastVersion());
	}

	@Test
	void checkNodeStatusLastVersion() throws Exception {
		mockApplicationContext();
		prepareEvent();
		final var sonar = toolMock(SONAR_TOOL);
		when(sonar.getLastVersion()).thenReturn("10.5", "10.6");

		// The refresh of an instance reads the latest version of its tool
		resourceMock.checkNodeStatus(SONAR);
		Assertions.assertEquals("10.5", reload(SONAR_TOOL).getLastVersion());

		// The refresh of a tool reads its own
		resourceMock.checkNodeStatus(SONAR_TOOL);
		Assertions.assertEquals("10.6", reload(SONAR_TOOL).getLastVersion());

		// A service has none
		resourceMock.checkNodeStatus("service:kpi");
		verify(sonar, times(2)).getLastVersion();
	}

	@Test
	void updateCredentialExpiryManual() {
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:6");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		node.setCredentialExpiry(EXPIRY);
		resource.update(node);
		var entity = reload("service:bt:jira:6");
		Assertions.assertEquals(EXPIRY, entity.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.MANUAL, entity.getCredentialExpirySource());

		// Cleared
		node.setCredentialExpiry(null);
		resource.update(node);
		entity = reload("service:bt:jira:6");
		Assertions.assertNull(entity.getCredentialExpiry());
		Assertions.assertNull(entity.getCredentialExpirySource());
	}

	@Test
	void updateCredentialExpiryAbsentKept() {
		// A client without this feature, such as an older UI or ligoj-cli, does not send the expiry: it is kept
		setManualExpiry("service:bt:jira:6", EXPIRY);
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:6");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		resource.update(node);
		final var entity = reload("service:bt:jira:6");
		Assertions.assertEquals(EXPIRY, entity.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.MANUAL, entity.getCredentialExpirySource());
	}

	@Test
	void updateCredentialExpiryDetectedKept() {
		repository.updateCredentialExpiry("service:bt:jira:6", EXPIRY, CredentialExpirySource.DETECTED);
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:6");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		// The form sends no date: the detected one is kept
		resource.update(node);
		final var entity = reload("service:bt:jira:6");
		Assertions.assertEquals(EXPIRY, entity.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.DETECTED, entity.getCredentialExpirySource());
	}

	@Test
	void updateCredentialExpiryDetectedWins() {
		repository.updateCredentialExpiry("service:bt:jira:6", EXPIRY, CredentialExpirySource.DETECTED);
		final var node = new NodeEditionVo();
		node.setId("service:bt:jira:6");
		node.setMode(SubscriptionMode.LINK);
		node.setName("Jira 7");
		node.setNode("service:bt:jira");
		// The form sends another date: the detected one is the expiry of the credentials really in use
		node.setCredentialExpiry(EXPIRY.plus(5, ChronoUnit.DAYS));
		resource.update(node);
		final var entity = reload("service:bt:jira:6");
		Assertions.assertEquals(EXPIRY, entity.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.DETECTED, entity.getCredentialExpirySource());
	}

	@Test
	void findAllCredentialExpiryLevel() {
		final var expiry = Instant.now().plus(3, ChronoUnit.DAYS);
		setManualExpiry(SONAR, expiry);
		final var vo = resource.findAll(newUriInfo(), null, "service:kpi:sonar", null, -1).getData().stream()
				.filter(n -> SONAR.equals(n.getId())).findFirst().orElseThrow();
		Assertions.assertEquals(expiry, vo.getCredentialExpiry());
		Assertions.assertEquals(CredentialExpirySource.MANUAL, vo.getCredentialExpirySource());
		Assertions.assertEquals(CredentialExpiryLevel.WARNING, vo.getCredentialExpiryLevel());
		Assertions.assertEquals(CredentialExpiryLevel.WARNING, resource.findById(SONAR).getCredentialExpiryLevel());
	}

	// External values

	private static final String PKEY_SECRET = "secret/data/ligoj/service:bt:jira:pkey";
	private static final String PASSWORD_SECRET = "secret/data/ligoj/service:bt:jira:password";

	@Autowired
	private ExternalSecretResolver resolver;

	/**
	 * Store a value, replacing the existing one of the same parameter and holder.
	 */
	private void store(final Node node, final Subscription subscription, final String parameter, final String data,
			final String external) {
		final var value = parameterValueRepository.findAll().stream()
				.filter(v -> v.getParameter().getId().equals(parameter)
						&& (node == null ? subscription.equals(v.getSubscription()) : node.equals(v.getNode())))
				.findFirst().orElseGet(() -> {
					final var created = new ParameterValue();
					created.setNode(node);
					created.setSubscription(subscription);
					created.setParameter(em.find(Parameter.class, parameter));
					return created;
				});
		value.setData(data);
		value.setExternal(external);
		parameterValueRepository.saveAndFlush(value);
	}

	@Test
	void findSubscriptionsWithParamsExternal() {
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		doReturn("resolved").when(store).read(PKEY_SECRET, "pkey");
		final var subscription = subscriptionRepository.findAllBy("node.id", "service:bt:jira:4").getFirst();
		store(null, subscription, "service:bt:jira:pkey", PKEY_SECRET, ParameterValue.EXTERNAL_MASTER);
		store(null, subscription, "service:bt:jira:password", cryptoHelper.encrypt("plain"), null);
		store(null, subscription, "service:bt:jira:user", "secret/data/ligoj/service:build:jenkins",
				ParameterValue.EXTERNAL_MASTER);
		em.clear();

		final var result = resource.findSubscriptionsWithParams("service:bt:jira:4");
		Assertions.assertEquals(1, result.size());
		final var parameters = result.values().iterator().next();
		Assertions.assertEquals("resolved", parameters.get("service:bt:jira:pkey"));
		Assertions.assertEquals("plain", parameters.get("service:bt:jira:password"));
		Assertions.assertEquals("10074", parameters.get("service:bt:jira:project"));
		Assertions.assertFalse(parameters.containsKey("service:bt:jira:user"));
	}

	@Test
	void checkSubscriptionsStatusExternalFailure() throws Exception {
		mockApplicationContext();
		final var store = ExternalSecretResolverTest.mockStore(resolver);
		doThrow(new org.jasypt.exceptions.EncryptionInitializationException("HTTP 503")).when(store).read(PASSWORD_SECRET,
				"password");
		final var jira6 = em.find(Node.class, "service:bt:jira:6");
		store(jira6, null, "service:bt:jira:password", PASSWORD_SECRET, ParameterValue.EXTERNAL_MASTER);

		// Every tool is UP, every subscription is UP
		final var tool = mock(JiraPluginResource.class);
		when(resourceMock.locator.getResourceExpected(ArgumentMatchers.anyString(), ArgumentMatchers.eq(ToolPlugin.class)))
				.thenReturn(tool);
		when(tool.checkStatus(ArgumentMatchers.anyString(), ArgumentMatchers.anyMap())).thenReturn(true);
		when(tool.checkSubscriptionStatus(ArgumentMatchers.anyInt(), ArgumentMatchers.anyString(),
				ArgumentMatchers.anyMap())).thenReturn(new SubscriptionStatusWithData());

		resourceMock.checkSubscriptionsStatus();

		// The node whose value cannot be resolved is DOWN, with its subscriptions, and is not called
		Assertions.assertEquals("DOWN", eventRepository.findFirstByNodeAndTypeOrderByIdDesc(jira6, EventType.STATUS).getValue());
		final var subscription = subscriptionRepository.findAllBy("node.id", "service:bt:jira:6").getFirst();
		Assertions.assertEquals("DOWN",
				eventRepository.findFirstBySubscriptionAndTypeOrderByIdDesc(subscription, EventType.STATUS).getValue());
		verify(tool, never()).checkStatus(ArgumentMatchers.eq("service:bt:jira:6"), ArgumentMatchers.anyMap());

		// The other nodes are still checked
		Assertions.assertEquals("UP", eventRepository
				.findFirstByNodeAndTypeOrderByIdDesc(em.find(Node.class, "service:bt:jira:4"), EventType.STATUS).getValue());
		Assertions.assertFalse(((javax.cache.Cache<?, ?>) cacheManager.getCache(ExternalSecretResolver.CACHE)
				.getNativeCache()).iterator().hasNext());

		// A manual check of this node reports it DOWN
		Assertions.assertEquals(NodeStatus.DOWN, resourceMock.checkNodeStatus("service:bt:jira:6"));

		// A node reported UP, whose values can no longer be resolved, has its subscriptions DOWN
		eventRepository.deleteAll(eventRepository.findAll().stream().filter(e -> subscription.equals(e.getSubscription())).toList());
		resourceMock.checkSubscriptionStatus(jira6, NodeStatus.UP);
		Assertions.assertEquals("DOWN",
				eventRepository.findFirstBySubscriptionAndTypeOrderByIdDesc(subscription, EventType.STATUS).getValue());
	}
}
