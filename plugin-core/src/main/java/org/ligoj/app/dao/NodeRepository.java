/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.dao;

import java.time.Instant;
import java.util.List;

import org.ligoj.app.api.SubscriptionMode;
import org.ligoj.app.iam.dao.DelegateOrgRepository;
import org.ligoj.app.model.CredentialExpirySource;
import org.ligoj.app.model.Node;
import org.ligoj.bootstrap.core.dao.RestRepository;
import org.ligoj.bootstrap.model.system.SystemUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link Node} repository
 */
public interface NodeRepository extends RestRepository<Node, String> {

	/**
	 * Match delegate.
	 */
	String MATCH_DELEGATE = "(n.id LIKE CONCAT(d.name, ':%') OR d.name=n.id) AND "
			+ DelegateOrgRepository.ASSIGNED_DELEGATE_D;

	/**
	 * Visible nodes condition.
	 */
	String VISIBLE_NODES_PART = "(" + SystemUser.IS_ADMIN + " OR EXISTS(SELECT 1 FROM DelegateNode d WHERE "
			+ MATCH_DELEGATE;

	/**
	 * Visible nodes condition.
	 */
	String VISIBLE_NODES = VISIBLE_NODES_PART + "))";

	/**
	 * Visible nodes condition to subscribe projects : either administrator, either can edit it, either administer it.
	 */
	String SUBSCRIBE_NODES = VISIBLE_NODES_PART
			+ " AND (d.canSubscribe = true OR d.canWrite = true OR d.canAdmin = true)))";

	/**
	 * Visible nodes condition for update : either administrator, either can edit it, either administer it.
	 */
	String WRITE_NODES = VISIBLE_NODES_PART + " AND (d.canWrite = true OR d.canAdmin = true)))";

	/**
	 * Visible nodes condition for deletion : either administrator, either administer it.
	 */
	String ADMIN_NODES = VISIBLE_NODES_PART + " AND d.canAdmin = true))";

	/**
	 * Return all nodes with all unsecured parameters.
	 *
	 * @return the nodes.
	 */
	@Query("SELECT n, p FROM Node n LEFT JOIN ParameterValue p ON (p.node = n AND p.external IS NULL"
			+ " AND p.parameter IN (SELECT param FROM Parameter param WHERE param.secured != TRUE)) ORDER BY UPPER(n.name)")
	List<Object[]> findAllWithValuesSecure();

	/**
	 * Return final nodes, so representing a node (running instance) of a tool.
	 *
	 * @return instance nodes considered as final .
	 */
	@Query("SELECT n FROM Node n INNER JOIN FETCH n.refined tool WHERE tool.refined IS NOT NULL ORDER BY UPPER(n.name)")
	List<Node> findAllInstance();

	/**
	 * Return final nodes, so representing a node (running instance) of a tool and visible for a given user.
	 *
	 * @param user The user requesting the nodes.
	 * @return instance nodes considered as final .
	 */
	@Query("SELECT n FROM Node n INNER JOIN FETCH n.refined tool WHERE tool.refined IS NOT NULL AND " + VISIBLE_NODES
			+ " ORDER BY UPPER(n.name)")
	List<Node> findAllInstance(String user);

	/**
	 * Count subscriptions by node and visible to a given user.
	 *
	 * @param user The user requesting the nodes.
	 * @return node subscriptions count
	 * @deprecated Visibility checked per subscription row: use {@link #countNodeSubscriptions()} filtered with
	 *             {@link #findAllVisibleIds(String)}.
	 */
	@Deprecated(since = "5.0.4")
	@Query("SELECT n.id, count(sub) FROM Subscription sub INNER JOIN sub.node n WHERE " + VISIBLE_NODES
			+ " GROUP BY n.id")
	List<Object[]> countNodeSubscriptions(String user);

	/**
	 * Count subscriptions by node, without visibility check: to be filtered with {@link #findAllVisibleIds(String)}.
	 *
	 * @return node subscriptions count
	 */
	@Query("SELECT sub.node.id, count(sub) FROM Subscription sub GROUP BY sub.node.id")
	List<Object[]> countNodeSubscriptions();

	/**
	 * Return the identifiers of the nodes visible for a given user.
	 *
	 * @param user The user requesting the nodes.
	 * @return The visible node identifiers.
	 */
	@Query("SELECT n.id FROM Node n WHERE " + VISIBLE_NODES)
	List<String> findAllVisibleIds(String user);

	/**
	 * Return a {@link Node} by its identifier if it is visible for the current user.
	 *
	 * @param id   The identifier to find.
	 * @param user The user requesting the node.
	 * @return The visible node or <code>null</code>.
	 */
	@Query("SELECT n FROM Node n WHERE n.id=:id AND " + VISIBLE_NODES)
	Node findOneVisible(String id, String user);

	/**
	 * Return a {@link Node} by its identifier if it is visible and writable for the current user.
	 *
	 * @param id   The identifier to find.
	 * @param user The user requesting the node.
	 * @return The visible node or <code>null</code>.
	 */
	@Query("SELECT n FROM Node n WHERE n.id=:id AND " + WRITE_NODES)
	Node findOneWritable(String id, String user);

	/**
	 * Return a {@link Node} by its identifier if it is visible and administered for the current user.
	 *
	 * @param id   The identifier to find.
	 * @param user The user requesting the node.
	 * @return The visible node or <code>null</code>.
	 */
	@Query("SELECT n FROM Node n WHERE n.id=:id AND " + ADMIN_NODES)
	Node findOneAdministrable(String id, String user);

	/**
	 * Return all visible {@link Node} for current user.
	 *
	 * @param user     The user requesting the nodes.
	 * @param criteria The optional criteria to match in the name.
	 * @param parent   The optional exact parent identifier. Special attention for 'service' value corresponding to the
	 *                 root, so matching the nodes without parent.
	 * @param mode     Expected subscription mode. When <code>null</code>, the node's mode is not checked.
	 * @param depth    The maximal depth. <code>0</code> means no refined, so services only. <code>1</code> means at
	 *                 most one refined level, so services and tools. For the other cases, there is no limit.
	 * @param page     The pagination.
	 * @return The visible nodes. Ordered by their identifier.
	 */
	@Query("SELECT n FROM Node n LEFT JOIN n.refined nr1 LEFT JOIN nr1.refined nr2"
			+ " WHERE (CAST(:parent as string) IS NULL OR (:parent = 'service' AND n.refined IS NULL) OR n.refined.id = :parent)"
			+ " AND (:depth < 0 OR :depth > 1 OR (:depth = 0 AND nr1 IS NULL) OR (:depth = 1 AND nr2 IS NULL))  "
			+ " AND (CAST(:mode as string) IS NULL OR n.mode = :mode OR n.mode = org.ligoj.app.api.SubscriptionMode.ALL)        "
			+ " AND (UPPER(n.name) LIKE UPPER(CONCAT(CONCAT('%',:criteria),'%'))) AND " + VISIBLE_NODES
			+ " ORDER BY n.id")
	Page<Node> findAllVisible(String user, String criteria, String parent, SubscriptionMode mode, int depth,
			Pageable page);

	/**
	 * Return a {@link Node} by its identifier if it is visible for current user and if this user can create a
	 * subscription on it.
	 *
	 * @param id   The identifier to find.
	 * @param user The user requesting the node.
	 * @return The visible node the user can subscribe or <code>null</code>.
	 */
	@Query("SELECT n FROM Node n WHERE n.id=:id AND " + SUBSCRIBE_NODES)
	Node findOneForSubscription(String id, String user);

	/**
	 * Return the amount of nodes having the parent node.
	 *
	 * @param node The parent node identifier. Directly or not.
	 * @return The amount of nodes having the parent node.
	 */
	@Query("SELECT count(id) FROM Node WHERE refined.refined.id = :node OR refined.id = :node")
	int countByRefined(String node);

	/**
	 * Store the credential expiry of a node. An update query: the status check of several nodes clears the persistence
	 * context between two nodes, so the node entity may be detached. It joins the caller's transaction, or runs in its
	 * own one: the scheduled status check runs without any.
	 *
	 * @param node   The node identifier.
	 * @param expiry The expiry, <code>null</code> when the credentials never expire.
	 * @param source The origin of the expiry.
	 */
	@Modifying
	@Transactional
	@Query("UPDATE Node SET credentialExpiry = :expiry, credentialExpirySource = :source WHERE id = :node")
	void updateCredentialExpiry(String node, Instant expiry, CredentialExpirySource source);

	/**
	 * Store the detected version of the tool a node calls. An update query, for the same reason as
	 * {@link #updateCredentialExpiry(String, Instant, CredentialExpirySource)}.
	 *
	 * @param node    The node identifier.
	 * @param version The detected version.
	 */
	@Modifying
	@Transactional
	@Query("UPDATE Node SET version = :version WHERE id = :node")
	void updateVersion(String node, String version);

	/**
	 * Store the latest released version of a tool on its node. An update query, for the same reason as
	 * {@link #updateCredentialExpiry(String, Instant, CredentialExpirySource)}.
	 *
	 * @param tool    The tool node identifier.
	 * @param version The latest version.
	 */
	@Modifying
	@Transactional
	@Query("UPDATE Node SET lastVersion = :version WHERE id = :tool")
	void updateLastVersion(String tool, String version);

	/**
	 * Return the nodes whose credentials expire at the latest at the given instant, the earliest first.
	 *
	 * @param limit The latest expiry to return.
	 * @return The nodes, possibly with an already passed expiry.
	 */
	@Query("SELECT n FROM Node n WHERE n.credentialExpiry IS NOT NULL AND n.credentialExpiry <= :limit ORDER BY n.credentialExpiry")
	List<Node> findAllCredentialExpiringBefore(Instant limit);
}
