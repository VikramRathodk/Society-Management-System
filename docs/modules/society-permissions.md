# Society permissions: per role and per person (authorization, extension)

Lets a society tune who may do what, in the web, without the platform: the **secretary** (or the
society admin) can change what a **role** may do in their society (e.g. COMMITTEE can't export the
visitor log here) and add or remove **single permissions for one person** on top of their role (e.g.
this committee member also records maintenance payments; that one can't approve complaints). Planned
2026-11-19 on backend branch `feature/staff-parking`; build steps A1–A4 below. It extends
[authorization](authorization.md); nothing else changes in the other modules.

## Today

Roles and their permissions are platform-wide (`role_permission`, `role_inheritance`) and only the
SUPER_ADMIN can change them (`PUT /api/roles/{code}/permissions`). Every society gets exactly the same
COMMITTEE, GUARD, RESIDENT. A society that wants "only the treasurer touches money" has to ask the
platform, which would change it for everyone.

## Decisions (product owner, 2026-11-19)

1. **Two layers, both per society.** Effective permissions of a person in a society =
   the platform's role default → **society role adjustments** (added/removed for that role in this
   society) → **person adjustments** (added/removed for this person in this society). A removal at
   the person layer beats an addition at the role layer and vice versa: the layer closest to the person
   wins.
2. **Who may edit:** COMMITTEE and above in the society (committee, chairman, secretary, admin; and the
   platform's SUPER_ADMIN), each within the ceiling below. New permissions `SOCIETY.PERMISSION.UPDATE`
   and `SOCIETY.PERMISSION.VIEW`, both on COMMITTEE (V39, 2026-11-22, moved UPDATE down from SECRETARY).
3. **Ceiling.** An editor changes only **roles and people ranked below them** (secretary: CHAIRMAN,
   COMMITTEE, GUARD, RESIDENT and their holders; admin: also SECRETARY), and can **grant only
   permissions they hold themselves** in that society. Committee edits RESIDENT and residents;
   chairman edits COMMITTEE, RESIDENT and their holders (not GUARD, which ranks under the secretary).
   **Nobody edits their own permissions.** A person
   holding several roles is edited only by someone who outranks all of them.
4. **Locked permissions** never editable by a society: platform and system codes (`SYSTEM.*`, platform
   billing, platform onboarding), the subscription/billing codes, and the permission-editing codes
   themselves (so delegation can't be passed down a chain). The plan gate still applies on top: adding
   `FINANCE.*` to someone in a Basic society still answers 402.
5. **Scope is kept.** Adjustments don't change *where* a permission works: for a flat-tied role
   (RESIDENT, OWNER, TENANT) an added permission works on that person's own flat only; to give
   society-wide powers, assign a society role (committee). Society role adjustments apply to **that
   role only** — they don't flow up to roles that inherit it (removing an export from COMMITTEE doesn't
   take it from SECRETARY).
6. **Safety around every change:**
   - **Audit history**: who changed which role or person, the permission, added/removed, reason
     (optional), when; viewable per person, per role and for the society, CSV.
   - **Notify the person** (`PERMISSIONS_CHANGED` push with a short summary); a role change notifies
     nobody individually but appears in the history.
   - **Reset to default**: one click drops a person's (or a role's) adjustments in this society.
   - **Copy and templates**: copy another person's adjustments onto someone, or save named
     **presets** per society ("Treasurer", "Gate supervisor") and apply them to a person; applying is
     recorded as ordinary changes (no live link to the preset).
7. **Effect is immediate**: the next request of the affected person uses the new set (the role cache is
   invalidated for that society; person adjustments are read with the person's grants).

## Who may do what (within one society)

| Action | Who | Permission |
|---|---|---|
| See the permission matrix of roles and people, the history | COMMITTEE and above | `SOCIETY.PERMISSION.VIEW` |
| Change a lower role's permissions in this society; add/remove a lower-ranked person's permissions; reset; presets; copy | COMMITTEE and above, ceiling as above | `SOCIETY.PERMISSION.UPDATE` |
| Same for every society | SUPER_ADMIN | platform |

## Data (next free migration, planned)

- `society_role_permission`: society, role, permission, effect (GRANT | REVOKE), changed by/at —
  unique per society, role, permission.
- `user_permission_override`: society, user, permission, effect (GRANT | REVOKE), changed by/at,
  preset id (if applied from one) — unique per society, user, permission. Removed when the person
  leaves the society's last role.
- `permission_preset` (society, name, description, created by/at) + `permission_preset_item`
  (preset, permission, effect).
- `permission_change_log`: society, target type (ROLE | USER), role or user, permission, change
  (GRANTED | REVOKED | RESET), reason, by, at.
- Permissions `SOCIETY.PERMISSION.VIEW` / `SOCIETY.PERMISSION.UPDATE`; a `locked` flag (or a fixed
  list in code) for the codes in decision 4.
- `AccessService.accessFor` applies the two layers when it builds each society's permission set, so
  every existing check (`can`, `canOnFlat`, `@RequiresPermission`, the society gate) sees them without
  change in the modules.

## Endpoints (planned)

- `GET /api/societies/{id}/permissions/catalog` — the editable permissions grouped by module → feature,
  with descriptions and whether the caller may grant each.
- Roles: `GET /api/societies/{id}/roles/{code}/permissions` (default, adjustments, effective),
  `PUT …/roles/{code}/permissions {grant: [], revoke: [], reason?}`,
  `POST …/roles/{code}/permissions/reset`.
- People: `GET /api/societies/{id}/members/{userId}/permissions` (from role, adjustments, effective,
  each permission marked "from role", "added", "removed"),
  `PUT …/members/{userId}/permissions {grant: [], revoke: [], reason?}`, `POST …/reset`,
  `POST …/copy-from/{otherUserId}`, `POST …/apply-preset/{presetId}`.
- Presets: `GET|POST /api/societies/{id}/permission-presets`, `PUT|DELETE /api/permission-presets/{id}`.
- History: `GET /api/societies/{id}/permissions/history?userId=&role=&from=&to=`, `…/export` (CSV).
- Errors: 403 when the target isn't below the caller or a granted code isn't held by the caller; 400
  for locked or unknown codes; 409 for editing oneself.

### Built in A1

- `GET /api/societies/{id}/permissions/catalog` — non-locked codes with module, feature, action,
  description and `canGrant` (caller may edit here and holds the code).
- `GET /api/societies/{id}/roles/permissions` (every society role) and `GET …/roles/{code}/permissions`
  — `defaults`, `granted`, `revoked`, `effective`, `editable`.
- `PUT …/roles/{code}/permissions {grant, revoke, reason?}` — the **full** wanted adjustment for the
  role (replaces what is stored; send empty lists to go back to the default). Grants already in the
  default and revokes not in it are dropped as no-ops.
- `GET|PUT /api/societies/{id}/members/{userId}/permissions` — same shape for a person: `roles`,
  `fromRole` (after the society's role adjustments), `added`, `removed`, `effective`, `editable`.
- Only codes the target actually **gains** must be held by the editor; removing never needs it.
- Every gained/lost code is a `permission_change_log` row (no row when nothing changes); a person
  change pushes `PERMISSIONS_CHANGED` (data: `societyId`) after commit.
- Locked (never changeable, hidden from views): `SYSTEM.*`, `PLATFORM.*`, `COMPLEX.*`,
  `SOCIETY.SUBSCRIPTION.*`, `SOCIETY.PERMISSION.*`, `SOCIETY.APPLICATION.*`, `SOCIETY.SETTINGS.CREATE|DELETE`
  (`PermissionLocks`).
- Caches `societyRolePermissions` (per society) and `userPermissionOverrides` (per person), evicted on
  every change. Migration V38 also creates the preset tables used in A2.

### Built in A2

- `POST …/roles/{code}/permissions/reset` and `POST …/members/{userId}/permissions/reset`, optional
  body `{reason}` — drop the adjustments; a `RESET` history line (only when something was stored) plus
  the codes gained/lost. Same ceiling as a change (a reset that would hand back a code the editor lacks
  is refused).
- `POST …/members/{userId}/permissions/copy-from/{otherUserId}` — the person gets exactly the other
  person's adjustments here (replacing their own); the source must be in the society (404) and not the
  same person (400). Default reason "Copied from <name>".
- Presets: `GET|POST /api/societies/{id}/permission-presets {name, description?, grant, revoke}`,
  `PUT|DELETE /api/permission-presets/{id}`. Names unique per society, case-insensitive (409); codes
  checked like a change, but a preset may hold codes its author lacks — the ceiling applies when it is
  applied. Viewers list them, editors keep them.
- `POST …/members/{userId}/permissions/apply-preset/{presetId}` — **merges** the preset onto the
  person's current adjustments (a preset item wins over what was there); rows it sets keep the preset id.
  Editing or deleting the preset later changes nobody. Preset of another society: 404.
- History: `GET /api/societies/{id}/permissions/history?userId=&role=&from=&to=` (local days,
  inclusive; newest first; at most 500 lines) with the person's and the editor's names, and
  `…/history/export` (CSV, up to 10,000 lines).
- When a person's last role in the society is removed, their adjustments there are dropped with a
  `RESET` line "Left the society" by nobody (`PermissionCleanup`, called from `UserService.removeRole`).

## Web (planned)

- **Settings → Roles & permissions**: one tab per role (CHAIRMAN, COMMITTEE, GUARD, RESIDENT…) with a
  tree of modules → features → actions and a checkbox each; changed boxes marked "custom for this
  society", platform default shown beside it, "Reset role", save with an optional reason.
- **Member page → Permissions**: the same tree for one person showing *from role* / *added* /
  *removed*, toggles, "Copy from…", "Apply preset…", "Reset to role", and that person's history.
- **Presets** list and editor; **History** with filters and CSV.
- Boxes the caller can't grant are disabled with "you don't have this permission"; locked ones hidden.
  After saving, the person's open web session picks up the change on its next call (the web refreshes
  its permission set when told by the push).

## Build steps

| Step | What | Done when |
|---|---|---|
| A1 ✅ | Migration, permissions, society role adjustments and person adjustments applied in `AccessService`, ceiling rules, locked codes, history, cache invalidation, push | Tests: closest layer wins; role edits don't flow up; flat-tied grants stay on own flat; can't edit self, equal or higher ranks; can't grant what you don't hold; locked codes refused; plan gate still 402; effect on the next request |
| A2 ✅ | Reset, copy from person, presets (create, edit, apply), history endpoints and CSV; adjustments cleared when a person leaves | Tests: reset restores the default; copy and preset respect the ceiling (codes the editor lacks are refused, not silently dropped); history rows for every change |
| A3 | Web: Roles & permissions page, member Permissions tab, presets, history; permission refresh on push | Unit tests, build |
| A4 ✅ | Postman folder, docs (authorization.md updated) | Full Postman run |

## Answered questions (product owner, 2026-11-19)

1. **What:** both — a role per society and single permissions per person.
2. **Ceiling:** only lower ranks, only permissions the editor holds, never oneself.
3. **Editors:** SECRETARY and ADMIN (chairman and committee can view). *Changed 2026-11-22: chairman
   and committee edit too, within the ceiling (V39).*
4. **Safety:** audit history, notify the person, reset to default, copy from a person and presets.

My calls (say if you want them changed): the closest layer wins; role adjustments don't flow up to
inheriting roles; adjustments never widen a flat role to society-wide; permission-editing and billing
codes are locked; a role change sends no individual pushes.

## Postman (A4)

Folder **23. Society permissions** (32 requests; cleanup renumbered 24), in the society from folders 2–5
with its own committee member: catalog and role views, guards given notice posting (works on the next
request), taken from one guard (person wins), self/higher/locked refusals, a resident's own-flat grant,
a preset created, applied and copied, history by person, by role and as CSV, then everything reset and
the committee member's role removed (their changes go, "Left the society"). Full run 2026-11-19:
514 requests, 799 assertions, 1 failure — the existing Cleanup "Delete the test resident" 409.
