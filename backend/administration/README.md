# Administration Module

## Purpose

Administration owns administrative HTTP boundaries, operational queries,
dynamic runtime-setting management and operational incident visibility.
Security owns users, identities, roles, permissions and authentication.

## Responsibilities

- expose Security user-administration commands;
- expose operational overview, settings and integration-health projections;
- manage approved dynamic settings with versioned history and rollback;
- search and retrieve operational incidents;
- keep operational concerns separate from Payment audit reporting.

## APIs

Security user administration:

```text
/internal/api/v1/administration/users
GET  /internal/api/v1/administration/directory-users/{username}
POST /internal/api/v1/administration/directory-users/{username}/provisioning
```

The directory lookup and provisioning endpoints are ADMIN-only delivery
boundaries over Security-owned application capabilities. Directory lookup is
read-only. Provisioning re-resolves the selected directory identity server-side
before mutation, assigns only explicit SIXPAY roles/permissions and never
derives authorities from LDAP groups.

The Administration frontend uses this boundary from the canonical
`Administration > Utilisateurs` workflow. It does not expose LDAP bind
configuration, service-account credentials or an editable `objectGUID`.

Operational queries:

```text
GET /internal/api/v1/administration/overview
GET /internal/api/v1/administration/settings
GET /internal/api/v1/administration/integrations
```

General parameter management (pending contract approval):

```text
GET  /internal/api/v1/administration/general-parameters
GET  /internal/api/v1/administration/general-parameters/history
GET  /internal/api/v1/administration/general-parameters/{typeCode}
POST /internal/api/v1/administration/general-parameters
PUT  /internal/api/v1/administration/general-parameters/{typeCode}
GET  /internal/api/v1/administration/general-parameters/{typeCode}/history
POST /internal/api/v1/administration/general-parameters/{typeCode}/restore
```

Administration only (ADMIN); no delete. RESTORE creates a new audited history event (not a rewrite). Values are read through the existing
GeneralParameterQueryUseCase used by Payment; audit is appended in the same transaction as mutation.
Pre-existing rows do not gain artificial history. Pending approval of the new physical contract,
its registry entry and V801 schema migration before merge/deployment.

Dynamic settings:

```text
GET  /internal/api/v1/administration/dynamic-settings
GET  /internal/api/v1/administration/dynamic-settings/{key}
PUT  /internal/api/v1/administration/dynamic-settings/{key}
GET  /internal/api/v1/administration/dynamic-settings/{key}/history
POST /internal/api/v1/administration/dynamic-settings/{key}/rollback
```

Incident queries:

```text
GET /internal/api/v1/incidents
GET /internal/api/v1/incidents/{incidentId}
```

## Boundaries

- Security owns canonical users, identities, LDAP directory discovery,
  provisioning semantics, roles, permissions and authentication.
- Administration owns the HTTP/UI delivery boundary and depends only on
  reviewed Security public application surfaces.
- Administration must not depend on Security infrastructure, LDAP/JNDI classes,
  Security JPA entities or Security repositories.
- LDAP groups never determine SIXPAY roles or permissions.
- Reporting owns immutable Payment audit queries and exports.
- Administration owns operational incidents and dynamic-setting persistence.
- Cross-module collaboration uses application ports.

## Validation

```bash
mvn -pl administration -am test
mvn -pl administration -am clean verify
```

## Persistence ownership

| Table | Purpose |
|---|---|
| `operational_incident` | Operational incident state |
| `operational_incident_timeline` | Incident timeline entries |
| `general_parameter` | General parameter values |
| `general_parameter_history` | Immutable history of UI-managed parameter changes |
| `dynamic_setting_value` | Current dynamic-setting values |
| `dynamic_setting_history` | Versioned dynamic-setting history |

Security-owned persistence is not duplicated by Administration.

## Database baseline

Current Flyway baseline:

```text
V800__administration_baseline.sql
V801__general_parameter_history.sql  # delivered migration: immutable
V802__general_parameter_restore.sql  # additive RESTORE operation and source-reference
```

