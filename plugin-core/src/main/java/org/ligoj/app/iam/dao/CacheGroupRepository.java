/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.iam.dao;

import java.util.List;

import org.ligoj.app.iam.model.CacheGroup;
import org.ligoj.bootstrap.core.dao.RestRepository;
import org.ligoj.bootstrap.model.system.SystemUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

/**
 * {@link CacheGroup} repository
 */
@SuppressWarnings("ALL")
public interface CacheGroupRepository extends RestRepository<CacheGroup, String>, CacheContainerRepository<CacheGroup> {

	/**
	 * Filter to determine the group is visible or not : brought by a delegate or one of the subgroups the current user
	 * is member.
	 */
	String VISIBLE_RESOURCE = "(" + SystemUser.IS_ADMIN  + " OR visibleGroupId(l.id,:user)=true)";

	/**
	 * Same as {@link #VISIBLE_RESOURCE}, evaluated row by row: faster when the rows are already narrowed by
	 * identifier, as the set-based form computes all the rows visible by the user first.
	 */
	String VISIBLE_ROW = "(" + SystemUser.IS_ADMIN + " OR visibleGroup(l.description,:user)=true)";

	/**
	 * Filter to determine the group is writable : brought only by a delegate.
	 */
	String WRITABLE_RESOURCE = "(" + SystemUser.IS_ADMIN + " OR writeGroupId(l.id,:user)=true)";

	/**
	 * Filter to determine the group is administered : brought only by a delegate.
	 */
	String ADMIN_RESOURCE = "(" + SystemUser.IS_ADMIN + " OR adminGroupId(l.id,:user)=true)";

	@Override
	@Query("FROM CacheGroup l WHERE (UPPER(cast(id as string)) LIKE UPPER(CONCAT(CONCAT('%',:criteria),'%'))) AND " + VISIBLE_RESOURCE)
	Page<CacheGroup> findAll(String user, String criteria, Pageable page);

	@Override
	@Query("FROM CacheGroup l WHERE " + VISIBLE_RESOURCE)
	List<CacheGroup> findAll(String user);

	@Override
	@Query("FROM CacheGroup l WHERE id=:id AND " + VISIBLE_ROW)
	CacheGroup findById(String user, String id);

	@Override
	@Query("FROM CacheGroup l WHERE (UPPER(cast(id as string)) LIKE UPPER(CONCAT(CONCAT('%',:criteria),'%'))) AND " + WRITABLE_RESOURCE)
	Page<CacheGroup> findAllWrite(String user, String criteria, Pageable page);

	@Override
	@Query("FROM CacheGroup l WHERE " + WRITABLE_RESOURCE)
	List<CacheGroup> findAllWrite(String user);

	@Override
	@Query("FROM CacheGroup l WHERE (UPPER(cast(id as string)) LIKE UPPER(CONCAT(CONCAT('%',:criteria),'%'))) AND " + ADMIN_RESOURCE)
	Page<CacheGroup> findAllAdmin(String user, String criteria, Pageable page);

	@Override
	@Query("FROM CacheGroup l WHERE " + ADMIN_RESOURCE)
	List<CacheGroup> findAllAdmin(String user);
}
