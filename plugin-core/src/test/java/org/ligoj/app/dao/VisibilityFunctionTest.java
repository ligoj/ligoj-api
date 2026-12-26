/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.dao;

import jakarta.transaction.Transactional;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.ligoj.app.iam.dao.CacheCompanyRepository;
import org.ligoj.app.iam.dao.CacheGroupRepository;
import org.ligoj.app.iam.model.CacheContainer;
import org.ligoj.app.iam.model.CacheGroup;
import org.ligoj.app.iam.model.DelegateOrg;
import org.ligoj.app.iam.model.DelegateType;
import org.ligoj.app.iam.model.ReceiverType;
import org.ligoj.app.model.CacheProjectGroup;
import org.ligoj.app.model.Node;
import org.ligoj.app.model.Project;
import org.ligoj.app.model.Subscription;
import org.ligoj.app.model.TaskSampleSubscription;
import org.ligoj.app.resource.AbstractOrgTest;
import org.ligoj.bootstrap.core.security.SecurityHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The set-based visibility functions return exactly the rows of the per-row functions they replace, for every user,
 * every row and every access level.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(locations = "classpath:/META-INF/spring/application-context-test.xml")
@Rollback
@Transactional
class VisibilityFunctionTest extends AbstractOrgTest {

	private static final String GROUPS = "SELECT l.id FROM CacheGroup l WHERE ";
	private static final String COMPANIES = "SELECT l.id FROM CacheCompany l WHERE ";
	private static final String PROJECTS = "SELECT p.pkey FROM Project p WHERE ";
	private static final String PROJECTS_CURRENT = PROJECTS + "p.teamLeader=:user OR EXISTS(SELECT 1 FROM CacheProjectGroup cpg"
			+ " INNER JOIN cpg.group cg WHERE cpg.project=p AND visibleProject(p.teamLeader,cg.description,:user)=true)";
	private static final String PROJECTS_NEXT = PROJECTS + "p.teamLeader=:user OR visibleProjectId(p.id,:user)=true";

	@Autowired
	private ProjectRepository projectRepository;

	@Autowired
	private SubscriptionRepository subscriptionRepository;

	@Autowired
	private TaskSampleSubscriptionRepository taskRepository;

	@Autowired
	private CacheGroupRepository groupRepository;

	@Autowired
	private CacheCompanyRepository companyRepository;

	@Autowired
	private SecurityHelper securityHelper;

	@BeforeEach
	void addDelegates() {
		// Received through the parent group "dig as" of "dig rha": write only
		delegate("dig as", ReceiverType.GROUP, "cn=dig as,cn=dig,ou=fonction,ou=groups,dc=sample,dc=com", DelegateType.TREE,
				"-", "cn=production,ou=branche,ou=groups,dc=sample,dc=com", true, false);
		// Received through the parent company "external" of "ing" and "ing-internal": admin only
		delegate("external", ReceiverType.COMPANY, "ou=external,ou=people,dc=sample,dc=com", DelegateType.COMPANY, "socygan",
				"ou=socygan,ou=external,ou=people,dc=sample,dc=com", false, true);
		// Received as user: write and admin
		delegate("jdoe4", ReceiverType.USER, null, DelegateType.GROUP, "biz agency", "cn=biz agency,ou=tools,dc=sample,dc=com",
				true, true);

		// Sub-group against parent group, two groups, no group
		project("eq-dig-as", "flast0", "dig as");
		project("eq-dig-rha", "flast0", "dig rha");
		project("eq-biz-manager", "flast0", "biz agency manager");
		project("eq-hub-paris", "flast0", "hub paris");
		project("eq-two", "flast0", "vigireport", "business solution");
		project("eq-none", "jdoe4");
		em.flush();
		em.clear();
	}

	private void project(final String pkey, final String teamLeader, final String... groups) {
		final var project = new Project();
		project.setPkey(pkey);
		project.setName(pkey);
		project.setTeamLeader(teamLeader);
		em.persist(project);
		final var subscription = new Subscription();
		subscription.setProject(project);
		subscription.setNode(em.find(Node.class, "service:bt:jira:6"));
		em.persist(subscription);
		for (final var group : groups) {
			final var projectGroup = new CacheProjectGroup();
			projectGroup.setProject(project);
			projectGroup.setGroup(em.find(CacheGroup.class, group));
			em.persist(projectGroup);
		}
	}

	private void delegate(final String receiver, final ReceiverType receiverType, final String receiverDn,
			final DelegateType type, final String name, final String dn, final boolean canWrite, final boolean canAdmin) {
		final var delegate = new DelegateOrg();
		delegate.setReceiver(receiver);
		delegate.setReceiverType(receiverType);
		delegate.setReceiverDn(receiverDn);
		delegate.setType(type);
		delegate.setName(name);
		delegate.setDn(dn);
		delegate.setCanWrite(canWrite);
		delegate.setCanAdmin(canAdmin);
		em.persist(delegate);
	}

	/**
	 * Every cached user, plus users without cache entry.
	 */
	private List<String> users() {
		final var users = new ArrayList<>(em.createQuery("SELECT id FROM CacheUser", String.class).getResultList());
		users.addAll(List.of(DEFAULT_USER, "any"));
		return users;
	}

	private List<String> ids(final String hql, final String user) {
		return em.createQuery(hql, String.class).setParameter("user", user).getResultList().stream().sorted().toList();
	}

	private List<String> ids(final Collection<? extends CacheContainer> containers) {
		return containers.stream().map(CacheContainer::getId).sorted().toList();
	}

	private void assertSame(final String user, final String current, final String next) {
		Assertions.assertEquals(ids(current, user), ids(next, user), user + ": " + next);
	}

	@Test
	void groups() {
		for (final var user : users()) {
			assertSame(user, GROUPS + "visibleGroup(l.description,:user)=true", GROUPS + "visibleGroupId(l.id,:user)=true");
			assertSame(user, GROUPS + "writedn(l.description,:user)=true", GROUPS + "writeGroupId(l.id,:user)=true");
			assertSame(user, GROUPS + "admindn(l.description,:user)=true", GROUPS + "adminGroupId(l.id,:user)=true");
		}
	}

	@Test
	void companies() {
		for (final var user : users()) {
			assertSame(user, COMPANIES + "visibleCompany(l.description,:user)=true",
					COMPANIES + "visibleCompanyId(l.id,:user)=true");
			assertSame(user, COMPANIES + "writedn(l.description,:user)=true", COMPANIES + "writeCompanyId(l.id,:user)=true");
			assertSame(user, COMPANIES + "admindn(l.description,:user)=true", COMPANIES + "adminCompanyId(l.id,:user)=true");
		}
	}

	/**
	 * The comparisons are not vacuous: each access level and each way of receiving a right is met.
	 */
	@Test
	void coverage() {
		Assertions.assertTrue(ids(GROUPS + "visibleGroupId(l.id,:user)=true", "fdaugan").contains("hub paris"));
		Assertions.assertTrue(ids(GROUPS + "writeGroupId(l.id,:user)=true", "jdoe4").contains("biz agency"));
		Assertions.assertTrue(ids(GROUPS + "adminGroupId(l.id,:user)=true", "jdoe4").contains("biz agency"));
		Assertions.assertTrue(ids(COMPANIES + "adminCompanyId(l.id,:user)=true", "jdoe5").contains("socygan"));
		Assertions.assertFalse(ids(COMPANIES + "writeCompanyId(l.id,:user)=true", "jdoe5").contains("socygan"));
		Assertions.assertTrue(ids(GROUPS + "writeGroupId(l.id,:user)=true", "fdoe2").contains("hub paris"));
		Assertions.assertFalse(ids(GROUPS + "adminGroupId(l.id,:user)=true", "fdoe2").contains("hub paris"));
		Assertions.assertTrue(ids(COMPANIES + "visibleCompanyId(l.id,:user)=true", "jdoe5").contains("ing-internal"));
		Assertions.assertEquals(List.of(), ids(GROUPS + "visibleGroupId(l.id,:user)=true", "any"));
	}

	/**
	 * Assert a repository list, its first page of one row with its count, and when given, the single lookup of every
	 * row.
	 */
	private void assertRepository(final String user, final List<String> expected, final List<String> all,
			final List<String> list, final Page<? extends CacheContainer> page, final Function<String, CacheContainer> one) {
		Assertions.assertEquals(expected, list, user);
		Assertions.assertEquals(expected.size(), page.getTotalElements(), user);
		Assertions.assertEquals(expected.stream().limit(1).toList(), ids(page.getContent()), user);
		if (one != null) {
			Assertions.assertEquals(expected, all.stream().filter(id -> one.apply(id) != null).toList(), user);
		}
	}

	private List<String> all(final String entity) {
		return em.createQuery("SELECT id FROM " + entity, String.class).getResultList().stream().sorted().toList();
	}

	@Test
	void repositories() {
		final var groups = all("CacheGroup");
		final var companies = all("CacheCompany");
		final var page = PageRequest.of(0, 1, Sort.by("id"));
		for (final var user : users()) {
			initSpringSecurityContext(user);
			assertRepository(user, ids(GROUPS + "visibleGroup(l.description,:user)=true", user), groups,
					ids(groupRepository.findAll(user)), groupRepository.findAll(user, "", page), id -> groupRepository.findById(user, id));
			assertRepository(user, ids(GROUPS + "writedn(l.description,:user)=true", user), null,
					ids(groupRepository.findAllWrite(user)), groupRepository.findAllWrite(user, "", page), null);
			assertRepository(user, ids(GROUPS + "admindn(l.description,:user)=true", user), null,
					ids(groupRepository.findAllAdmin(user)), groupRepository.findAllAdmin(user, "", page), null);
			assertRepository(user, ids(COMPANIES + "visibleCompany(l.description,:user)=true", user), companies,
					ids(companyRepository.findAll(user)), companyRepository.findAll(user, "", page),
					id -> companyRepository.findById(user, id));
			assertRepository(user, ids(COMPANIES + "writedn(l.description,:user)=true", user), null,
					ids(companyRepository.findAllWrite(user)), companyRepository.findAllWrite(user, "", page), null);
			assertRepository(user, ids(COMPANIES + "admindn(l.description,:user)=true", user), null,
					ids(companyRepository.findAllAdmin(user)), companyRepository.findAllAdmin(user, "", page), null);
		}
	}

	/**
	 * An administrator without any delegation nor membership sees every row.
	 */
	@Test
	void repositoriesAdmin() {
		final var user = "any";
		initSpringSecurityContext(user, new SimpleGrantedAuthority(SecurityHelper.ADMIN));
		Assertions.assertTrue(securityHelper.isAdmin());
		final var groups = all("CacheGroup");
		final var companies = all("CacheCompany");
		final var page = PageRequest.of(0, 1, Sort.by("id"));
		assertRepository(user, groups, groups, ids(groupRepository.findAll(user)), groupRepository.findAll(user, "", page),
				id -> groupRepository.findById(user, id));
		assertRepository(user, groups, null, ids(groupRepository.findAllWrite(user)),
				groupRepository.findAllWrite(user, "", page), null);
		assertRepository(user, groups, null, ids(groupRepository.findAllAdmin(user)),
				groupRepository.findAllAdmin(user, "", page), null);
		assertRepository(user, companies, companies, ids(companyRepository.findAll(user)),
				companyRepository.findAll(user, "", page), id -> companyRepository.findById(user, id));
		assertRepository(user, companies, null, ids(companyRepository.findAllWrite(user)),
				companyRepository.findAllWrite(user, "", page), null);
		assertRepository(user, companies, null, ids(companyRepository.findAllAdmin(user)),
				companyRepository.findAllAdmin(user, "", page), null);
		final var projects = em.createQuery("SELECT pkey FROM Project", String.class).getResultList().stream().sorted().toList();
		assertProjects(user, projects);
	}

	@Test
	void projects() {
		for (final var user : users()) {
			assertSame(user, PROJECTS_CURRENT, PROJECTS_NEXT);
		}
	}

	/**
	 * The project comparison is not vacuous: membership of the group or of a parent group, delegation, team leader.
	 */
	@Test
	void projectsCoverage() {
		Assertions.assertTrue(ids(PROJECTS_NEXT, "mmartin").containsAll(List.of("eq-dig-as", "eq-dig-rha")));
		Assertions.assertTrue(ids(PROJECTS_NEXT, "jdoe4").containsAll(List.of("eq-dig-rha", "eq-none", "eq-two")));
		Assertions.assertFalse(ids(PROJECTS_NEXT, "jdoe4").contains("eq-dig-as"));
		Assertions.assertTrue(ids(PROJECTS_NEXT, "fdoe2").containsAll(List.of("eq-biz-manager", "eq-hub-paris")));
		Assertions.assertTrue(ids(PROJECTS_NEXT, "wuser").contains("eq-biz-manager"));
		Assertions.assertEquals(List.of(), ids(PROJECTS_NEXT, "any"));
	}

	/**
	 * Assert the project page with its count, the visible subscriptions, and the given subscriptions visible.
	 */
	private void assertProjects(final String user, final List<String> expected) {
		final var all = projectRepository.findAllLight(user, "", PageRequest.of(0, 100, Sort.by("pkey")));
		Assertions.assertEquals(expected, all.getContent().stream().map(r -> ((Project) r[0]).getPkey()).sorted().toList(), user);
		final var first = projectRepository.findAllLight(user, "", PageRequest.of(0, 1, Sort.by("pkey")));
		Assertions.assertEquals(expected.size(), first.getTotalElements(), user);
		final var subscribed = em.createQuery("SELECT DISTINCT s.project.pkey FROM Subscription s", String.class).getResultList();
		final var expectedSubscribed = expected.stream().filter(subscribed::contains).toList();
		Assertions.assertEquals(expectedSubscribed,
				subscriptionRepository.findAllVisibleLight(user).stream().map(r -> (String) r[3]).distinct().sorted().toList(), user);
		final var subscriptions = em.createQuery("SELECT id FROM Subscription", Integer.class).getResultList();
		Assertions.assertEquals(expectedSubscribed, subscriptionRepository.findAllVisible(subscriptions, user).stream()
				.map(s -> s.getProject().getPkey()).distinct().sorted().toList(), user);
	}

	@Test
	void projectRepositories() {
		for (final var user : users()) {
			initSpringSecurityContext(user);
			assertProjects(user, ids(PROJECTS_CURRENT, user));
		}
	}

	/**
	 * Create one task per subscription: running, succeeded and failed in turn.
	 */
	private List<TaskSampleSubscription> newTasks() {
		final var tasks = new ArrayList<TaskSampleSubscription>();
		final var subscriptions = em.createQuery("FROM Subscription ORDER BY id", Subscription.class).getResultList();
		for (var i = 0; i < subscriptions.size(); i++) {
			final var task = new TaskSampleSubscription();
			task.setLocked(subscriptions.get(i));
			task.setAuthor(DEFAULT_USER);
			task.setStart(new Date());
			if (i % 3 > 0) {
				task.setEnd(new Date());
				task.setFailed(i % 3 == 2);
			}
			em.persist(task);
			tasks.add(task);
		}
		em.flush();
		return tasks;
	}

	/**
	 * Return the sorted identifiers of the tasks locking a subscription of a project visible by the user, with the
	 * current per-row function, and matching the filter.
	 */
	private List<Integer> visibleTasks(final List<TaskSampleSubscription> tasks, final String user,
			final Predicate<TaskSampleSubscription> filter) {
		final var projects = ids(PROJECTS_CURRENT, user);
		return tasks.stream().filter(t -> projects.contains(t.getLocked().getProject().getPkey())).filter(filter)
				.map(TaskSampleSubscription::getId).sorted().toList();
	}

	private List<Integer> taskIds(final Collection<TaskSampleSubscription> tasks) {
		return tasks.stream().map(TaskSampleSubscription::getId).sorted().toList();
	}

	@Test
	void tasks() {
		final var tasks = newTasks();
		final var fdoe2 = visibleTasks(tasks, "fdoe2", t -> true);
		Assertions.assertTrue(!fdoe2.isEmpty() && fdoe2.size() < tasks.size());
		for (final var user : users()) {
			initSpringSecurityContext(user);
			Assertions.assertEquals(visibleTasks(tasks, user, t -> true), taskIds(taskRepository.findAllVisible(user)), user);
		}
		initSpringSecurityContext("any", new SimpleGrantedAuthority(SecurityHelper.ADMIN));
		Assertions.assertEquals(taskIds(tasks), taskIds(taskRepository.findAllVisible("any")));
	}

	@Test
	void tasksCount() {
		final var tasks = newTasks();
		for (final var user : users()) {
			initSpringSecurityContext(user);
			final var expected = List.of((long) visibleTasks(tasks, user, t -> true).size(),
					(long) visibleTasks(tasks, user, t -> t.getEnd() == null).size(),
					(long) visibleTasks(tasks, user, t -> t.getEnd() != null && t.isFailed()).size());
			Assertions.assertEquals(expected, Arrays.stream(taskRepository.countVisibleByStatus(user).getFirst())
					.map(n -> ((Number) n).longValue()).toList(), user);
		}
	}

	@Test
	void tasksPage() {
		final var tasks = newTasks();
		for (final var user : users()) {
			initSpringSecurityContext(user);
			final var visible = visibleTasks(tasks, user, t -> true);
			final var first = taskRepository.findAllVisible(user, true, true, true, PageRequest.of(0, 1, Sort.by("id")));
			Assertions.assertEquals(visible.size(), first.getTotalElements(), user);
			Assertions.assertEquals(visible.stream().limit(1).toList(), taskIds(first.getContent()), user);
			Assertions.assertEquals(visibleTasks(tasks, user, t -> t.getEnd() != null && t.isFailed()), taskIds(taskRepository
					.findAllVisible(user, false, false, true, PageRequest.of(0, 100, Sort.by("id"))).getContent()), user);
		}
	}
}
