# Authorization & Roles (`authorization`)

Dynamic roles and hierarchical permission codes. Status: ✅ built (M1, dynamic roles in V3).

## Concepts
- **Permission codes** are `MODULE.RESOURCE.ACTION` (e.g. `COMPLAINT.TICKET.VIEW`), seeded by migrations
  into the `permission` table. Constants used in code live in `Permissions`; `PermissionsCatalogTest`
  fails if a constant has no row.
- **Roles** are rows in `role`: scope `PLATFORM` or `SOCIETY`, optional `requires_flat` (e.g. RESIDENT),
  `all_permissions` (SUPER_ADMIN). Custom roles can be created per platform.
- **Inheritance** (`role_inheritance`): a role gets the permissions of the roles below it.
  Built-in: `SUPER_ADMIN > ADMIN > SECRETARY > CHAIRMAN > COMMITTEE > RESIDENT`, and `SECRETARY > GUARD`
  (CHAIRMAN added in V26; it holds COMMITTEE's permissions, no direct grants yet).
- **Scope**: a user holds a role per society (`user_role`). Flat-tied roles act only on their flat's
  records; other society roles act society-wide. `Access` answers `can`, `canSocietyWide`, `canOnFlat`,
  `flatsWith`, and rank checks (`outranks`, `canGrant`, `canManage`).
- `@RequiresPermission` is the coarse gate (held anywhere); controllers then check the specific society
  or flat through `AccessService.current()`.
- **Society gate:** the caller's per-society checks (`can`, `canSocietyWide`, `canOnFlat`, `requireIn`)
  also pass through a `SocietyGate` when one exists (the subscription module's: plan modules and
  suspension, see [subscription](subscription.md)). It may throw `PaymentRequiredException` (402), or
  answer a reason, which makes the check false and turns the request's later "missing permission" into
  a 402 with that reason. Platform grants and `accessFor(…)` audiences skip it.
- **Society permissions** (V38, see [society-permissions](society-permissions.md)): a society can change
  what a role may do there and what one person may do there. `AccessService.accessFor` builds each
  society's set as *platform default → society role adjustment (that role only, not the roles that
  inherit it) → person adjustment*; the layer closest to the person wins, and a person's added code
  stays on their own flat when they hold only flat roles there. Every check above sees the result, so
  modules need nothing extra. Locked codes (`PermissionLocks`: system, platform, complex, subscription,
  applications, permission editing, society create/delete) are never changed by a society.
  Editors (`SOCIETY.PERMISSION.UPDATE`, committee and above) change only lower roles and lower-ranked
  people, never themselves, and can give only codes they hold (`Access.holds`).

## Endpoints

| Method | Path | Permission | Notes |
|---|---|---|---|
| GET | `/api/permissions` | `SYSTEM.PERMISSION.VIEW` | Full catalog |
| GET | `/api/roles` | `SYSTEM.ROLE.VIEW` | |
| GET | `/api/roles/assignable?societyId=` | any role-assigning user | Roles the caller may hand out there |
| GET | `/api/roles/{code}` | `SYSTEM.ROLE.VIEW` | |
| POST | `/api/roles` | `SYSTEM.ROLE.CREATE` (platform) | Custom role |
| PATCH | `/api/roles/{code}` | `SYSTEM.ROLE.UPDATE` (platform) | |
| PUT | `/api/roles/{code}/permissions` | `SYSTEM.PERMISSION.UPDATE` (platform) | Replace direct grants |
| PUT | `/api/roles/{code}/inherits` | `SYSTEM.ROLE.UPDATE` (platform) | Replace inherited roles |
| DELETE | `/api/roles/{code}` | `SYSTEM.ROLE.DELETE` (platform) | |

Role writes are platform-wide, so they need the permission at platform scope (SUPER_ADMIN).

Per society (`SOCIETY.PERMISSION.VIEW` to read — committee and above; `…UPDATE` to change — secretary
and above; details and error codes in [society-permissions](society-permissions.md)):

| Method | Path | Notes |
|---|---|---|
| GET | `/api/societies/{id}/permissions/catalog` | Changeable codes, `canGrant` per code |
| GET | `/api/societies/{id}/roles/permissions` | Every society role: defaults, granted, revoked, effective |
| GET / PUT | `/api/societies/{id}/roles/{code}/permissions` | PUT `{grant, revoke, reason?}` replaces the role's adjustment |
| POST | `/api/societies/{id}/roles/{code}/permissions/reset` | Back to the platform default |
| GET / PUT | `/api/societies/{id}/members/{userId}/permissions` | A person: fromRole, added, removed, effective |
| POST | `…/members/{userId}/permissions/reset` · `/copy-from/{otherUserId}` · `/apply-preset/{presetId}` | |
| GET / POST | `/api/societies/{id}/permission-presets` | |
| PUT / DELETE | `/api/permission-presets/{id}` | |
| GET | `/api/societies/{id}/permissions/history[/export]?userId=&role=&from=&to=` | JSON or CSV |

The member endpoints and the history live in the user module (`MemberPermissionController`), which
owns role assignments and names; a person's change pushes `PERMISSIONS_CHANGED` to them.

## Tables
`permission`, `role`, `role_inheritance`, `role_permission`; per society `society_role_permission`,
`user_permission_override`, `permission_preset` (+ `_item`), `permission_change_log`. Role lookups are
cached (Caffeine, 10 min TTL — bounds staleness after manual SQL edits), and so are the society and
person adjustments (`societyRolePermissions`, `userPermissionOverrides`), evicted on every change.

## Adding permissions for a new module
1. Insert the codes in the module's migration, and grant them to the lowest built-in role that should
   hold them (higher roles inherit).
2. Add constants to `Permissions`.
3. Document the role matrix in the module's doc.
