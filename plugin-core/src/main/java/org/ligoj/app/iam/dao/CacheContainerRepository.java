/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.iam.dao;

import java.util.List;

import org.ligoj.app.iam.model.CacheContainer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.NoRepositoryBean;

/**
 * {@link CacheContainer} base repository, the security filtered queries shared by the cached containers: groups and
 * companies.
 * <p>
 * Implementor contract: this interface declares no query. Each sub-interface overrides every method with a
 * <code>@Query</code> on its own entity, aliased <code>l</code>, and binds the <code>:user</code> parameter, and also
 * <code>:criteria</code> and <code>:id</code> when the method takes them. Without it, Spring Data tries to derive a
 * query from the method name, and the application fails at startup. {@link CacheGroupRepository} and
 * {@link CacheCompanyRepository} are the implementations.
 * <p>
 * Each query keeps the rows the user can access, and every row for an administrator:
 * <ul>
 * <li>Visible: the row is a container of the user, or is under it: a sub-group of one of his groups, or his company
 * and its sub-companies. A delegation to the user also makes visible its DN and the rows under it.</li>
 * <li>Writable: only brought by a delegation with <code>can_write</code>.</li>
 * <li>Administered: only brought by a delegation with <code>can_admin</code>.</li>
 * </ul>
 * A delegation reaches the user as receiver, through one of his groups or a parent group, or through his company or
 * a parent company.
 * <p>
 * The list and page queries use the set-based SQL functions on the row identifier, such as
 * <code>visibleGroupId(l.id,:user)</code>: the user's granting DNs are computed once per query. The single row
 * lookup {@link #findById(String, String)} uses the per-row SQL functions on the row DN, such as
 * <code>visibleGroup(l.description,:user)</code>, which are faster when only one row is checked.
 *
 * @param <C> Cache container type.
 */
@SuppressWarnings("ALL")
@NoRepositoryBean
public interface CacheContainerRepository<C extends CacheContainer> {

	/**
	 * All visible containers regarding the security, and the criteria. Implementors declare the query, see the
	 * interface documentation.
	 *
	 * @param user     The user requesting the operation.
	 * @param criteria Optional criteria.
	 * @param page     Page control.
	 * @return The pagination result.
	 */
	@SuppressWarnings("unused")
	Page<C> findAll(String user, String criteria, Pageable page);

	/**
	 * All visible containers regarding the security. Implementors declare the query, see the interface documentation.
	 *
	 * @param user The user requesting the operation.
	 * @return The visible items.
	 */
	@SuppressWarnings("unused")
	List<C> findAll(String user);

	/**
	 * All visible containers regarding the security with write access, and the criteria. Implementors declare the
	 * query, see the interface documentation.
	 *
	 * @param user     The user requesting the operation.
	 * @param criteria Optional criteria.
	 * @param page     Page control.
	 * @return The pagination result.
	 */
	@SuppressWarnings("unused")
	Page<C> findAllWrite(String user, String criteria, Pageable page);

	/**
	 * All visible containers regarding the security with write access. Implementors declare the query, see the
	 * interface documentation.
	 *
	 * @param user The user requesting the operation.
	 * @return The visible items.
	 */
	@SuppressWarnings("unused")
	List<C> findAllWrite(String user);

	/**
	 * All visible containers regarding the security with administration access, and the criteria. Implementors declare
	 * the query, see the interface documentation.
	 *
	 * @param user     The user requesting the operation.
	 * @param criteria Optional criteria.
	 * @param page     Page control.
	 * @return The pagination result.
	 */
	@SuppressWarnings("unused")
	Page<C> findAllAdmin(String user, String criteria, Pageable page);

	/**
	 * All visible containers regarding the security with administration access. Implementors declare the query, see
	 * the interface documentation.
	 *
	 * @param user The user requesting the operation.
	 * @return The visible items.
	 */
	@SuppressWarnings("unused")
	List<C> findAllAdmin(String user);

	/**
	 * Return a container matching to the given identifier and also visible by the given user. Implementors declare the
	 * query with the per-row SQL function, see the interface documentation.
	 *
	 * @param user The user requesting the operation.
	 * @param id   The container's identifier to find.
	 * @return a container matching to the given identifier and also visible by the given user. May be <code>null</code>
	 */
	@SuppressWarnings("unused")
	C findById(String user, String id);

}
