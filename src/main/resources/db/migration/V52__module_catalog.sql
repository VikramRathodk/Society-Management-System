-- The module catalog: the product's modules as data (the same list docs/MODULES.md describes), and
-- which paid modules each plan includes, as rows instead of a comma-separated column.

-- One row per module, built or not. `paid` modules work only when the society's plan includes them; the rest
-- are core (in every plan). `permission_prefix` is the first part of the module's permission codes
-- (MAINTENANCE.BILL.VIEW → MAINTENANCE): the subscription gate uses it to find a permission's paid module.
CREATE TABLE app_module (
    id                 SMALLSERIAL   PRIMARY KEY,
    number             SMALLINT      NOT NULL UNIQUE,
    code               VARCHAR(30)   NOT NULL UNIQUE,
    name               VARCHAR(80)   NOT NULL,
    category           VARCHAR(30)   NOT NULL CHECK (category IN ('FOUNDATION', 'SOCIETY_SETUP', 'GATE_SECURITY',
                           'COMMUNITY', 'MONEY', 'FACILITIES_OPERATIONS', 'INSIGHTS', 'PLATFORM')),
    status             VARCHAR(20)   NOT NULL CHECK (status IN ('BUILT', 'PARTIAL', 'NOT_STARTED')),
    package_name       VARCHAR(40),
    paid               BOOLEAN       NOT NULL DEFAULT FALSE,
    permission_prefix  VARCHAR(30)   UNIQUE,
    description        VARCHAR(500),
    sort_order         SMALLINT      NOT NULL DEFAULT 0,
    updated_at         TIMESTAMPTZ
);

INSERT INTO app_module (number, code, name, category, status, package_name, paid, permission_prefix, description, sort_order) VALUES
    -- Foundation
    (1,  'COMMON',          'Common',                        'FOUNDATION', 'BUILT', 'common', FALSE, NULL, 'Shared plumbing: errors, photo storage, CSV export, the Razorpay client, scheduled jobs.', 1),
    (2,  'AUTH',            'Sign-in',                       'FOUNDATION', 'BUILT', 'auth', FALSE, NULL, 'Login, sessions and security.', 2),
    (3,  'USER',            'Users',                         'FOUNDATION', 'BUILT', 'user', FALSE, NULL, 'Profiles, passwords, activating and deactivating accounts.', 3),
    (4,  'AUTHORIZATION',   'Roles & permissions',           'FOUNDATION', 'BUILT', 'authorization', FALSE, NULL, 'Roles, permissions per society and per person, with history.', 4),
    (27, 'NOTIFICATION',    'Notifications',                 'FOUNDATION', 'PARTIAL', 'notification', FALSE, NULL, 'Push notifications. No in-app inbox or preferences yet.', 27),
    (29, 'AUDIT',           'Audit log',                     'FOUNDATION', 'PARTIAL', NULL, FALSE, NULL, 'Per-module history only; no single audit log yet.', 29),
    (32, 'INTEGRATION',     'Integrations',                  'FOUNDATION', 'NOT_STARTED', NULL, FALSE, NULL, NULL, 32),
    (37, 'MESSAGING',       'SMS & WhatsApp messages',       'FOUNDATION', 'NOT_STARTED', NULL, FALSE, NULL, 'OTP sign-in, visitor approvals and dues reminders by SMS or WhatsApp.', 37),
    -- Society setup
    (5,  'SOCIETY',         'Society management',            'SOCIETY_SETUP', 'BUILT', 'society', FALSE, NULL, 'Societies and their settings.', 5),
    (6,  'STRUCTURE',       'Society structure',             'SOCIETY_SETUP', 'BUILT', 'society', FALSE, NULL, 'Wings and flats.', 6),
    (7,  'ONBOARDING',      'Onboarding',                    'SOCIETY_SETUP', 'BUILT', 'onboarding', FALSE, NULL, 'Registration, setup wizard, flats from a pattern, residents from a spreadsheet, go-live.', 7),
    (8,  'INVITATION',      'Invitations',                   'SOCIETY_SETUP', 'BUILT', 'invitation', FALSE, NULL, 'Invite people by link or QR code.', 8),
    (9,  'RESIDENT',        'Residents & membership',        'SOCIETY_SETUP', 'PARTIAL', 'user', FALSE, NULL, 'Residency is a role on a flat; no move-in/out or tenancy workflow yet.', 9),
    (35, 'STATUTORY',       'Statutory registers',           'SOCIETY_SETUP', 'NOT_STARTED', NULL, FALSE, NULL, 'Co-operative society registers: members (I-Form), J-Register, shares and nominations.', 35),
    -- Gate & security
    (10, 'VISITOR',         'Visitors',                      'GATE_SECURITY', 'BUILT', 'visitor', FALSE, NULL, 'The guard logs visitors with a photo; residents approve from their phone.', 10),
    (11, 'STAFF',           'Staff',                         'GATE_SECURITY', 'BUILT', 'staff', FALSE, NULL, 'Domestic help and society staff, ID cards, code check-in, attendance.', 11),
    (21, 'INCIDENT',        'Incidents & emergencies',       'GATE_SECURITY', 'NOT_STARTED', NULL, FALSE, NULL, 'SOS to the guard and committee.', 21),
    (33, 'PARCEL',          'Parcels & deliveries',          'GATE_SECURITY', 'NOT_STARTED', NULL, FALSE, NULL, 'The guard logs a parcel; the resident collects it.', 33),
    -- Community
    (13, 'COMPLAINT',       'Complaints',                    'COMMUNITY', 'BUILT', 'complaint', FALSE, NULL, 'Tickets per flat with status and a timeline.', 13),
    (22, 'NOTICE',          'Notices',                       'COMMUNITY', 'BUILT', 'notice', FALSE, NULL, 'Notice board with moderation.', 22),
    (23, 'COMMUNICATION',   'Chat',                          'COMMUNITY', 'NOT_STARTED', NULL, FALSE, NULL, 'Left out on purpose: WhatsApp groups do this.', 23),
    (24, 'POLICIES',        'Rules & policies',              'COMMUNITY', 'BUILT', 'policy', TRUE, 'POLICY', 'Versioned society rules that residents acknowledge.', 24),
    (25, 'DOCUMENT',        'Documents',                     'COMMUNITY', 'NOT_STARTED', NULL, FALSE, NULL, 'Bye-laws, NOCs, minutes and receipts in one place.', 25),
    (26, 'GOVERNANCE',      'Meetings & governance',         'COMMUNITY', 'BUILT', 'governance', TRUE, 'GOVERNANCE', 'AGMs, quorum, secret e-voting, resolutions and minutes.', 26),
    (34, 'POLL',            'Polls & surveys',               'COMMUNITY', 'NOT_STARTED', NULL, FALSE, NULL, 'Quick polls outside meetings.', 34),
    -- Money
    (14, 'MAINTENANCE',     'Maintenance billing',           'MONEY', 'BUILT', 'maintenance', TRUE, 'MAINTENANCE', 'Bills, late fees, receipts, dues and reminders.', 14),
    (15, 'FINANCE',         'Finance & accounts',            'MONEY', 'BUILT', 'finance', TRUE, 'FINANCE', 'Double-entry books, approvals, reports and bank reconciliation.', 15),
    (16, 'ONLINE_PAYMENTS', 'Online payments',               'MONEY', 'BUILT', 'payment', TRUE, 'PAYMENT', 'Residents pay maintenance online through Razorpay.', 16),
    (36, 'UTILITY',         'Utility metering',              'MONEY', 'NOT_STARTED', NULL, FALSE, NULL, 'Water and electricity meter readings billed per flat.', 36),
    -- Facilities & operations
    (17, 'PARKING',         'Parking',                       'FACILITIES_OPERATIONS', 'BUILT', 'parking', TRUE, 'PARKING', 'Slots, stickers, visitor parking and fines.', 17),
    (18, 'FACILITY',        'Facilities & amenities',        'FACILITIES_OPERATIONS', 'NOT_STARTED', NULL, FALSE, NULL, 'Clubhouse, gym and hall booking.', 18),
    (19, 'ASSET',           'Assets',                        'FACILITIES_OPERATIONS', 'NOT_STARTED', NULL, FALSE, NULL, 'Lifts, pumps, DG sets and their service dates.', 19),
    (12, 'VENDOR',          'Vendors',                       'FACILITIES_OPERATIONS', 'NOT_STARTED', NULL, FALSE, NULL, NULL, 12),
    (20, 'WORK_ORDER',      'Work orders',                   'FACILITIES_OPERATIONS', 'NOT_STARTED', NULL, FALSE, NULL, 'Jobs for staff and vendors, linked to complaints.', 20),
    -- Insights
    (28, 'REPORTING',       'Reports & dashboards',          'INSIGHTS', 'BUILT', 'reporting', FALSE, NULL, 'Dashboard counts and charts per role.', 28),
    -- Platform
    (30, 'SUBSCRIPTION',    'Subscription & billing',        'PLATFORM', 'BUILT', 'subscription', FALSE, NULL, 'Plans, invoices, payments and suspension.', 30),
    (31, 'PLATFORM_ADMIN',  'Platform administration',       'PLATFORM', 'PARTIAL', NULL, FALSE, NULL, 'Super-admin actions inside each module.', 31);

-- Which paid modules each plan includes. "Everything, including modules added later" is a flag on the plan.
CREATE TABLE plan_module (
    plan_id      BIGINT       NOT NULL REFERENCES plan (id) ON DELETE CASCADE,
    module_code  VARCHAR(30)  NOT NULL REFERENCES app_module (code) ON UPDATE CASCADE,
    PRIMARY KEY (plan_id, module_code)
);

ALTER TABLE plan ADD COLUMN all_modules BOOLEAN NOT NULL DEFAULT FALSE;

-- Carry over what each plan includes today, from the comma-separated column.
UPDATE plan SET all_modules = TRUE
WHERE 'ALL' = ANY (string_to_array(replace(modules, ' ', ''), ','));

INSERT INTO plan_module (plan_id, module_code)
SELECT p.id, m.code
FROM plan p
CROSS JOIN LATERAL unnest(string_to_array(replace(p.modules, ' ', ''), ',')) AS listed (code)
JOIN app_module m ON m.code = listed.code AND m.paid;

-- The old column is no longer read; kept (with its default) for one release so a rollback still works,
-- then dropped.
COMMENT ON COLUMN plan.modules IS 'Replaced by plan_module and plan.all_modules (V52); to be dropped.';
