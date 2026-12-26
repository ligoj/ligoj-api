-- Synthetic bench data for the organization visibility queries (projects, subscriptions, groups, companies,
-- delegations). Fictional names only: run it on an empty database built from the Ligoj schema, never on real data.
--
-- Shape:
-- * 63 companies: people > internal|external > int-01..10 | ext-001..050
-- * 5000 users + the principal "bench" (company int-01, not administrator)
-- * 1000 projects prj-0001..1000 spread over 100 customers ou=cust-001..100,ou=project
-- * 3 LDAP subscriptions per project, so 3 groups: prj-NNNN, and its sub-groups prj-NNNN-dev and prj-NNNN-ops
-- * 200 functional groups fn-001..200
-- * memberships: 4 groups per user; "bench" is member of a group of 166 projects (main or dev group), fn-001, fn-002
-- * "bench" is team leader of 10 projects
-- * 1000 delegations: 10 to "bench", 10 to the groups of "bench" (5 of them to a parent group), 5 to the company of
--   "bench" (2 of them to its parent company), 975 to other users, groups and companies
BEGIN;

TRUNCATE ligoj_parameter_value, ligoj_subscription, ligoj_cache_project_group, ligoj_cache_membership,
	ligoj_delegate_org, ligoj_delegate_node, ligoj_cache_user, ligoj_cache_group, ligoj_cache_company,
	ligoj_project, ligoj_parameter, ligoj_node, s_user CASCADE;

-- Companies
INSERT INTO ligoj_cache_company (id, name, description) VALUES
	('people', 'people', 'ou=people,dc=sample,dc=com'),
	('internal', 'internal', 'ou=internal,ou=people,dc=sample,dc=com'),
	('external', 'external', 'ou=external,ou=people,dc=sample,dc=com');
INSERT INTO ligoj_cache_company (id, name, description)
	SELECT 'int-' || lpad(i::text, 2, '0'), 'int-' || lpad(i::text, 2, '0'),
		'ou=int-' || lpad(i::text, 2, '0') || ',ou=internal,ou=people,dc=sample,dc=com'
	FROM generate_series(1, 10) i;
INSERT INTO ligoj_cache_company (id, name, description)
	SELECT 'ext-' || lpad(i::text, 3, '0'), 'ext-' || lpad(i::text, 3, '0'),
		'ou=ext-' || lpad(i::text, 3, '0') || ',ou=external,ou=people,dc=sample,dc=com'
	FROM generate_series(1, 50) i;

-- Users: the 60 leaf companies in turn
INSERT INTO ligoj_cache_user (id, first_name, last_name, company)
	SELECT 'user' || lpad(i::text, 5, '0'), 'First' || i, 'Last' || i,
		CASE WHEN i % 60 < 10 THEN 'int-' || lpad((i % 60 + 1)::text, 2, '0')
			ELSE 'ext-' || lpad((i % 60 - 9)::text, 3, '0') END
	FROM generate_series(1, 5000) i;
INSERT INTO ligoj_cache_user (id, first_name, last_name, company) VALUES ('bench', 'Bench', 'User', 'int-01');
INSERT INTO s_user (login) VALUES ('bench');

-- Groups: 3 per project, then the functional ones
INSERT INTO ligoj_cache_group (id, name, description)
	SELECT g.id, g.id, g.dn FROM generate_series(1, 1000) p,
		LATERAL (SELECT 'prj-' || lpad(p::text, 4, '0') AS pk,
			'ou=cust-' || lpad(((p - 1) % 100 + 1)::text, 3, '0') || ',ou=project,dc=sample,dc=com' AS ou) x,
		LATERAL (VALUES (x.pk, 'cn=' || x.pk || ',' || x.ou),
			(x.pk || '-dev', 'cn=' || x.pk || '-dev,cn=' || x.pk || ',' || x.ou),
			(x.pk || '-ops', 'cn=' || x.pk || '-ops,cn=' || x.pk || ',' || x.ou)) g(id, dn);
INSERT INTO ligoj_cache_group (id, name, description)
	SELECT 'fn-' || lpad(i::text, 3, '0'), 'fn-' || lpad(i::text, 3, '0'),
		'cn=fn-' || lpad(i::text, 3, '0') || ',ou=fonction,ou=groups,dc=sample,dc=com'
	FROM generate_series(1, 200) i;

-- Memberships of the other users: one main, one dev, one ops and one functional group
INSERT INTO ligoj_cache_membership (id, "group", "user")
	SELECT row_number() OVER (), g, 'user' || lpad(u::text, 5, '0') FROM generate_series(1, 5000) u,
		LATERAL (VALUES ('prj-' || lpad((u * 7 % 1000 + 1)::text, 4, '0')),
			('prj-' || lpad((u * 13 % 1000 + 1)::text, 4, '0') || '-dev'),
			('prj-' || lpad((u * 31 % 1000 + 1)::text, 4, '0') || '-ops'),
			('fn-' || lpad((u % 200 + 1)::text, 3, '0'))) m(g);
-- Memberships of "bench": projects multiple of 6, the main group when multiple of 12, the dev group otherwise
INSERT INTO ligoj_cache_membership (id, "group", "user")
	SELECT 100000 + row_number() OVER (), g, 'bench' FROM (
		SELECT 'prj-' || lpad(p::text, 4, '0') || CASE WHEN p % 12 = 0 THEN '' ELSE '-dev' END AS g
		FROM generate_series(6, 1000, 6) p
		UNION ALL VALUES ('fn-001'), ('fn-002')) m;

-- Projects: "bench" leads 10 of them
INSERT INTO ligoj_project (id, name, pkey, description, team_leader)
	SELECT p, 'Project ' || lpad(p::text, 4, '0'), 'prj-' || lpad(p::text, 4, '0'), 'Bench project ' || p,
		CASE WHEN p % 100 = 7 THEN 'bench' ELSE 'user' || lpad((p * 17 % 5000 + 1)::text, 5, '0') END
	FROM generate_series(1, 1000) p;

-- LDAP node and its subscriptions: one per project group
INSERT INTO ligoj_node (id, name, mode, refined) VALUES
	('service:id', 'Identity', 'ALL', NULL),
	('service:id:ldap', 'LDAP', 'ALL', 'service:id'),
	('service:id:ldap:bench', 'LDAP bench', 'ALL', 'service:id:ldap');
INSERT INTO ligoj_parameter (id, mandatory, mode, secured, type, owner) VALUES
	('service:id:group', false, 'ALL', false, 'TEXT', 'service:id'),
	('service:id:ou', false, 'ALL', false, 'TEXT', 'service:id'),
	('service:id:parent-group', false, 'ALL', false, 'TEXT', 'service:id');
INSERT INTO ligoj_subscription (id, project, node)
	SELECT (p - 1) * 3 + k, p, 'service:id:ldap:bench' FROM generate_series(1, 1000) p, generate_series(1, 3) k;
INSERT INTO ligoj_cache_project_group (id, project, "group")
	SELECT (p - 1) * 3 + k, p, 'prj-' || lpad(p::text, 4, '0') || (ARRAY['', '-dev', '-ops'])[k]
	FROM generate_series(1, 1000) p, generate_series(1, 3) k;
INSERT INTO ligoj_parameter_value (id, subscription, parameter, data)
	SELECT row_number() OVER (), s, prm, v FROM (
		SELECT (p - 1) * 3 + k AS s, 'service:id:group' AS prm,
			'prj-' || lpad(p::text, 4, '0') || (ARRAY['', '-dev', '-ops'])[k] AS v
		FROM generate_series(1, 1000) p, generate_series(1, 3) k
		UNION ALL
		SELECT (p - 1) * 3 + k, 'service:id:ou', 'cust-' || lpad(((p - 1) % 100 + 1)::text, 3, '0')
		FROM generate_series(1, 1000) p, generate_series(1, 3) k
		UNION ALL
		SELECT (p - 1) * 3 + k, 'service:id:parent-group', 'prj-' || lpad(p::text, 4, '0')
		FROM generate_series(1, 1000) p, generate_series(2, 3) k) v;

-- Delegations of "bench" (ids 1-25)
INSERT INTO ligoj_delegate_org (id, receiver, receiver_type, receiver_dn, type, name, dn, can_write, can_admin) VALUES
	-- 10 to the user
	(1, 'bench', 'USER', NULL, 'GROUP', 'prj-0501', 'cn=prj-0501,ou=cust-001,ou=project,dc=sample,dc=com', true, false),
	(2, 'bench', 'USER', NULL, 'GROUP', 'prj-0502', 'cn=prj-0502,ou=cust-002,ou=project,dc=sample,dc=com', true, true),
	(3, 'bench', 'USER', NULL, 'GROUP', 'prj-0503', 'cn=prj-0503,ou=cust-003,ou=project,dc=sample,dc=com', false, false),
	(4, 'bench', 'USER', NULL, 'GROUP', 'prj-0504-dev', 'cn=prj-0504-dev,cn=prj-0504,ou=cust-004,ou=project,dc=sample,dc=com', true, true),
	(5, 'bench', 'USER', NULL, 'TREE', '-', 'ou=cust-051,ou=project,dc=sample,dc=com', true, false),
	(6, 'bench', 'USER', NULL, 'TREE', '-', 'ou=cust-052,ou=project,dc=sample,dc=com', false, false),
	(7, 'bench', 'USER', NULL, 'TREE', '-', 'ou=cust-053,ou=project,dc=sample,dc=com', true, true),
	(8, 'bench', 'USER', NULL, 'COMPANY', 'ext-001', 'ou=ext-001,ou=external,ou=people,dc=sample,dc=com', true, false),
	(9, 'bench', 'USER', NULL, 'COMPANY', 'ext-002', 'ou=ext-002,ou=external,ou=people,dc=sample,dc=com', true, true),
	(10, 'bench', 'USER', NULL, 'GROUP', 'fn-010', 'cn=fn-010,ou=fonction,ou=groups,dc=sample,dc=com', true, false),
	-- 10 to groups of the user: 5 to his direct groups (11-15), 5 to the parent group of one of his dev groups (16-20)
	(11, 'prj-0012', 'GROUP', 'cn=prj-0012,ou=cust-012,ou=project,dc=sample,dc=com', 'TREE', '-', 'ou=cust-061,ou=project,dc=sample,dc=com', true, false),
	(12, 'prj-0024', 'GROUP', 'cn=prj-0024,ou=cust-024,ou=project,dc=sample,dc=com', 'TREE', '-', 'ou=cust-062,ou=project,dc=sample,dc=com', false, false),
	(13, 'prj-0036', 'GROUP', 'cn=prj-0036,ou=cust-036,ou=project,dc=sample,dc=com', 'TREE', '-', 'ou=cust-063,ou=project,dc=sample,dc=com', true, true),
	(14, 'fn-001', 'GROUP', 'cn=fn-001,ou=fonction,ou=groups,dc=sample,dc=com', 'GROUP', 'prj-0601', 'cn=prj-0601,ou=cust-001,ou=project,dc=sample,dc=com', true, false),
	(15, 'fn-002', 'GROUP', 'cn=fn-002,ou=fonction,ou=groups,dc=sample,dc=com', 'GROUP', 'prj-0602', 'cn=prj-0602,ou=cust-002,ou=project,dc=sample,dc=com', true, true),
	(16, 'prj-0006', 'GROUP', 'cn=prj-0006,ou=cust-006,ou=project,dc=sample,dc=com', 'COMPANY', 'ext-003', 'ou=ext-003,ou=external,ou=people,dc=sample,dc=com', true, false),
	(17, 'prj-0018', 'GROUP', 'cn=prj-0018,ou=cust-018,ou=project,dc=sample,dc=com', 'COMPANY', 'ext-004', 'ou=ext-004,ou=external,ou=people,dc=sample,dc=com', true, true),
	(18, 'prj-0030', 'GROUP', 'cn=prj-0030,ou=cust-030,ou=project,dc=sample,dc=com', 'TREE', '-', 'ou=cust-064,ou=project,dc=sample,dc=com', true, false),
	(19, 'prj-0042', 'GROUP', 'cn=prj-0042,ou=cust-042,ou=project,dc=sample,dc=com', 'GROUP', 'prj-0603', 'cn=prj-0603,ou=cust-003,ou=project,dc=sample,dc=com', false, false),
	(20, 'prj-0054', 'GROUP', 'cn=prj-0054,ou=cust-054,ou=project,dc=sample,dc=com', 'TREE', '-', 'ou=cust-065,ou=project,dc=sample,dc=com', true, true),
	-- 5 to the company of the user: 3 to his company, 2 to its parent company
	(21, 'int-01', 'COMPANY', 'ou=int-01,ou=internal,ou=people,dc=sample,dc=com', 'TREE', '-', 'ou=cust-071,ou=project,dc=sample,dc=com', true, false),
	(22, 'int-01', 'COMPANY', 'ou=int-01,ou=internal,ou=people,dc=sample,dc=com', 'TREE', '-', 'ou=cust-072,ou=project,dc=sample,dc=com', false, false),
	(23, 'int-01', 'COMPANY', 'ou=int-01,ou=internal,ou=people,dc=sample,dc=com', 'COMPANY', 'ext-005', 'ou=ext-005,ou=external,ou=people,dc=sample,dc=com', true, true),
	(24, 'internal', 'COMPANY', 'ou=internal,ou=people,dc=sample,dc=com', 'TREE', '-', 'ou=cust-073,ou=project,dc=sample,dc=com', true, false),
	(25, 'internal', 'COMPANY', 'ou=internal,ou=people,dc=sample,dc=com', 'COMPANY', 'ext-006', 'ou=ext-006,ou=external,ou=people,dc=sample,dc=com', false, false);

-- 975 delegations not related to "bench": receivers are other users, groups of projects not multiple of 6,
-- functional groups fn-003+, and leaf companies other than int-01. Targets are project groups, customers, companies.
INSERT INTO ligoj_delegate_org (id, receiver, receiver_type, receiver_dn, type, name, dn, can_write, can_admin)
	SELECT i, r.receiver, r.rtype, r.rdn, t.type, t.name, t.dn, i % 2 = 0, i % 5 = 0
	FROM generate_series(26, 1000) i,
		LATERAL (SELECT CASE WHEN i % 4 < 2 THEN 'USER' WHEN i % 4 = 2 THEN 'GROUP' ELSE 'COMPANY' END AS rtype,
			(i * 37 % 1000) + 1 AS p, i * 11 % 59 AS c) x,
		LATERAL (SELECT 'prj-' || lpad((CASE WHEN x.p % 6 = 0 THEN x.p + 1 ELSE x.p END)::text, 4, '0') AS pk,
			CASE WHEN x.c < 9 THEN 'int-' || lpad((x.c + 2)::text, 2, '0') ELSE 'ext-' || lpad((x.c - 8)::text, 3, '0') END AS cid) y,
		LATERAL (SELECT CASE x.rtype WHEN 'USER' THEN 'user' || lpad((i * 7 % 5000 + 1)::text, 5, '0')
				WHEN 'GROUP' THEN CASE WHEN i % 3 = 0 THEN 'fn-' || lpad((i % 198 + 3)::text, 3, '0') ELSE y.pk END
				ELSE y.cid END AS receiver,
			x.rtype,
			CASE x.rtype WHEN 'USER' THEN NULL
				WHEN 'GROUP' THEN (SELECT description FROM ligoj_cache_group WHERE id =
					CASE WHEN i % 3 = 0 THEN 'fn-' || lpad((i % 198 + 3)::text, 3, '0') ELSE y.pk END)
				ELSE (SELECT description FROM ligoj_cache_company WHERE id = y.cid) END AS rdn) r,
		LATERAL (SELECT CASE WHEN i % 20 < 12 THEN 'GROUP' WHEN i % 20 < 17 THEN 'TREE' ELSE 'COMPANY' END AS type) tt,
		LATERAL (SELECT tt.type,
			CASE tt.type WHEN 'GROUP' THEN g.id WHEN 'TREE' THEN '-' ELSE co.id END AS name,
			CASE tt.type WHEN 'GROUP' THEN g.description
				WHEN 'TREE' THEN 'ou=cust-' || lpad((i % 100 + 1)::text, 3, '0') || ',ou=project,dc=sample,dc=com'
				ELSE co.description END AS dn
			FROM (SELECT id, description FROM ligoj_cache_group WHERE id = 'prj-' || lpad((i * 29 % 1000 + 1)::text, 4, '0')) g,
				(SELECT id, description FROM ligoj_cache_company WHERE id = 'ext-' || lpad((i % 50 + 1)::text, 3, '0')) co) t;

-- Node delegations: "bench" may subscribe, 30 others
INSERT INTO ligoj_delegate_node (id, receiver, receiver_type, name, can_subscribe, can_write, can_admin) VALUES
	(1, 'bench', 'USER', 'service:id', true, true, false);
INSERT INTO ligoj_delegate_node (id, receiver, receiver_type, name, can_subscribe, can_write, can_admin)
	SELECT i, 'user' || lpad((i * 101 % 5000 + 1)::text, 5, '0'), 'USER', 'service:id', true, false, false
	FROM generate_series(2, 31) i;

COMMIT;
ANALYZE;
