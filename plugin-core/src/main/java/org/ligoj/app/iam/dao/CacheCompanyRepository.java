/*
 * Licensed under MIT (https://github.com/ligoj/ligoj/blob/master/LICENSE)
 */
package org.ligoj.app.iam.dao;

import java.util.List;

import org.ligoj.app.iam.model.CacheCompany;
import org.ligoj.bootstrap.core.dao.RestRepository;
import org.ligoj.bootstrap.model.system.SystemUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;

/**
 * {@link CacheCompany} repository
 */
@SuppressWarnings("ALL")
public interface CacheCompanyRepository
		extends RestRepository<CacheCompany, String>, CacheContainerRepository<CacheCompany> {

	/**
	 * Filter to determine the company is visible or not.
	 */
	String VISIBLE_RESOURCE = "(" + SystemUser.IS_ADMIN + " OR visibleCompanyId(l.id,:user)=true)";

	/**
	 * Same as {@link #VISIBLE_RESOURCE}, evaluated row by row: faster when the rows are already narrowed by
	 * identifier, as the set-based form computes all the rows visible by the user first.
	 */
	String VISIBLE_ROW = "(" + SystemUser.IS_ADMIN + " OR visibleCompany(l.description,:user)=true)";

	/**
	 * Filter to determine the company is writable : brought only by a delegate.
	 */
	String WRITABLE_RESOURCE = "(" + SystemUser.IS_ADMIN + " OR writeCompanyId(l.id,:user)=true)";

	/**
	 * Filter to determine the company is administered : brought only by a delegate.
	 */
	String ADMIN_RESOURCE = "(" + SystemUser.IS_ADMIN + " OR adminCompanyId(l.id,:user)=true)";

	@Override
	@Query("FROM CacheCompany l WHERE (UPPER(cast(id as string)) LIKE UPPER(CONCAT(CONCAT('%',:criteria),'%'))) AND "
			+ VISIBLE_RESOURCE)
	Page<CacheCompany> findAll(String user, String criteria, Pageable page);

	@Override
	@Query("FROM CacheCompany l WHERE " + VISIBLE_RESOURCE)
	List<CacheCompany> findAll(String user);

	@Override
	@Query("FROM CacheCompany l WHERE id=:id AND " + VISIBLE_ROW)
	CacheCompany findById(String user, String id);

	@Override
	@Query("FROM CacheCompany l WHERE (UPPER(cast(id as string)) LIKE UPPER(CONCAT(CONCAT('%',:criteria),'%'))) AND " + WRITABLE_RESOURCE)
	Page<CacheCompany> findAllWrite(String user, String criteria, Pageable page);

	@Override
	@Query("FROM CacheCompany l WHERE " + WRITABLE_RESOURCE)
	List<CacheCompany> findAllWrite(String user);

	@Override
	@Query("FROM CacheCompany l WHERE (UPPER(cast(id as string)) LIKE UPPER(CONCAT(CONCAT('%',:criteria),'%'))) AND " + ADMIN_RESOURCE)
	Page<CacheCompany> findAllAdmin(String user, String criteria, Pageable page);

	@Override
	@Query("FROM CacheCompany l WHERE " + ADMIN_RESOURCE)
	List<CacheCompany> findAllAdmin(String user);
}
