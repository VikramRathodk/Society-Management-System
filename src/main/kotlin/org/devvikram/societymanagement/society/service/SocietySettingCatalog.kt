package org.devvikram.societymanagement.society.service

import java.math.BigInteger

enum class SettingType { BOOLEAN, INTEGER, TEXT, CHOICE }

// Sections of the settings page, in display order.
enum class SettingGroup(val label: String) {
    MAINTENANCE("Maintenance"),
    MEMBERSHIP("Membership & invitations"),
    FINANCE("Finance & accounts"),
    POLICIES("Rules & policies"),
    GOVERNANCE("Meetings & governance"),
    STAFF("Staff & domestic help"),
    PARKING("Parking"),
    ONLINE_PAYMENTS("Online payments"),
}

// What one setting is. Values are stored as text: "true"/"false", a whole number, or the string itself.
data class SettingDefinition(
    val key: String,
    val group: SettingGroup,
    val label: String,
    val description: String,
    val type: SettingType,
    val defaultValue: String,
    val min: Long? = null,
    val max: Long? = null,
    val maxLength: Int? = null,
    val options: List<String> = emptyList(),
    // TEXT only: a non-empty value must match it; `formatHint` says how, in the error.
    val format: Regex? = null,
    val formatHint: String? = null,
) {
    init {
        require(type != SettingType.CHOICE || options.isNotEmpty()) { "Setting $key needs options" }
        require(normalize(typed(defaultValue)) == defaultValue) { "Setting $key has an invalid default" }
    }

    // The stored form of a value from a JSON request body; IllegalArgumentException (400) if it doesn't fit.
    fun normalize(raw: Any): String = when (type) {
        SettingType.BOOLEAN -> (raw as? Boolean ?: invalid("true or false")).toString()
        SettingType.INTEGER -> {
            val number = when (raw) {
                is Int -> raw.toLong()
                is Long -> raw
                is BigInteger -> if (raw.bitLength() < 64) raw.toLong() else invalid("a whole number")
                else -> invalid("a whole number")
            }
            if (min != null && number < min || max != null && number > max) invalid(rangeText())
            number.toString()
        }
        SettingType.TEXT -> {
            val text = (raw as? String ?: invalid("text")).trim()
            if (maxLength != null && text.length > maxLength) invalid("at most $maxLength characters")
            if (format != null && text.isNotEmpty() && !format.matches(text)) invalid(formatHint ?: "in the expected format")
            text
        }
        SettingType.CHOICE -> {
            val choice = raw as? String ?: invalid("one of ${options.joinToString()}")
            if (choice !in options) invalid("one of ${options.joinToString()}")
            choice
        }
    }

    // A stored value as the JSON type the client sees.
    fun typed(stored: String): Any = when (type) {
        SettingType.BOOLEAN -> stored.toBooleanStrict()
        SettingType.INTEGER -> stored.toLong()
        SettingType.TEXT, SettingType.CHOICE -> stored
    }

    private fun rangeText() = when {
        min != null && max != null -> "a whole number from $min to $max"
        min != null -> "a whole number of at least $min"
        else -> "a whole number of at most $max"
    }

    private fun invalid(expected: String): Nothing =
        throw IllegalArgumentException("Setting $key must be $expected")
}

object SocietySettingKeys {
    const val TENANTS_SEE_MAINTENANCE = "tenantsSeeMaintenance"
    const val ACCEPT_ADVANCE_PAYMENTS = "acceptAdvancePayments"
    const val INVITE_EXPIRY_DAYS = "inviteExpiryDays"
    const val RESIDENTS_CAN_INVITE = "residentsCanInvite"
    const val RESIDENT_INVITES_NEED_APPROVAL = "residentInvitesNeedApproval"
    const val MAX_RESIDENTS_PER_FLAT = "maxResidentsPerFlat"
    const val FINANCIAL_YEAR_START_MONTH = "financialYearStartMonth"
    const val FINANCE_APPROVAL_ABOVE = "financeApprovalAbove"
    const val RESIDENTS_SEE_FINANCE_SUMMARY = "residentsSeeFinanceSummary"
    const val RECONCILIATION_MATCH_DAYS = "reconciliationMatchDays"
    const val POLICY_APPROVAL_REQUIRED = "policyApprovalRequired"
    const val POLICY_SELF_APPROVAL_ALLOWED = "policySelfApprovalAllowed"
    const val POLICY_REMINDER_DAYS = "policyReminderDays"
    const val AGM_NOTICE_DAYS = "agmNoticeDays"
    const val SGM_NOTICE_DAYS = "sgmNoticeDays"
    const val COMMITTEE_NOTICE_DAYS = "committeeNoticeDays"
    const val GENERAL_QUORUM_PERCENT = "generalQuorumPercent"
    const val GENERAL_QUORUM_CAP = "generalQuorumCap"
    const val COMMITTEE_QUORUM_PERCENT = "committeeQuorumPercent"
    const val MEETING_REMINDER_HOURS = "meetingReminderHours"
    const val STAFF_VERIFICATION_REQUIRED = "staffVerificationRequired"
    const val STAFF_ARRIVAL_PUSH_DEFAULT = "staffArrivalPushDefault"
    const val STAFF_AUTO_CHECKOUT_TIME = "staffAutoCheckoutTime"
    const val MAX_STAFF_PER_FLAT = "maxStaffPerFlat"
    const val MAX_CAR_SLOTS_PER_FLAT = "maxCarSlotsPerFlat"
    const val MAX_BIKE_SLOTS_PER_FLAT = "maxBikeSlotsPerFlat"
    const val MAX_VEHICLES_PER_FLAT = "maxVehiclesPerFlat"
    const val VEHICLE_APPROVAL_REQUIRED = "vehicleApprovalRequired"
    const val PARKING_CHARGE_CAR_COVERED = "parkingChargeCarCovered"
    const val PARKING_CHARGE_CAR_OPEN = "parkingChargeCarOpen"
    const val PARKING_CHARGE_BIKE = "parkingChargeBike"
    const val PARKING_CHARGE_OTHER = "parkingChargeOther"
    const val FREE_SLOTS_PER_FLAT = "freeSlotsPerFlat"
    const val VISITOR_PARKING_HOURS = "visitorParkingHours"
    const val VISITOR_OVERSTAY_HOURLY_CHARGE = "visitorOverstayHourlyCharge"
    const val VIOLATION_FINE_AMOUNT = "violationFineAmount"
    const val ONLINE_PAYMENTS_ENABLED = "onlinePaymentsEnabled"
    const val ONLINE_PAYMENT_FEE_MODE = "onlinePaymentFeeMode"
    const val ONLINE_PAYMENT_CONVENIENCE_PERCENT = "onlinePaymentConveniencePercent"
    const val ONLINE_PAYMENT_CONVENIENCE_FIXED = "onlinePaymentConvenienceFixed"
    const val ONLINE_PAYMENT_MINIMUM = "onlinePaymentMinimum"
}

// Every society setting. To add one: add a definition here (and a key constant if code reads it).
// The settings API and page pick it up; societies get the default until they change it.
object SocietySettingCatalog {
    val all: List<SettingDefinition> = listOf(
        SettingDefinition(
            key = SocietySettingKeys.TENANTS_SEE_MAINTENANCE,
            group = SettingGroup.MAINTENANCE,
            label = "Tenants see maintenance bills",
            description = "Off: only a flat's owner and family see its bills, payments and dues, and get bill " +
                "notifications. On: tenants do too. Committee members and above always see every flat.",
            type = SettingType.BOOLEAN,
            defaultValue = "false",
        ),
        SettingDefinition(
            key = SocietySettingKeys.ACCEPT_ADVANCE_PAYMENTS,
            group = SettingGroup.MAINTENANCE,
            label = "Accept advance payments",
            description = "On: a payment can be more than the flat owes; the rest is kept as the flat's credit " +
                "and pays its next bills when they are issued. Off: payments above what is owed are refused.",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
        ),
        SettingDefinition(
            key = SocietySettingKeys.INVITE_EXPIRY_DAYS,
            group = SettingGroup.MEMBERSHIP,
            label = "Invitation link expiry (days)",
            description = "How long an invitation link and its QR code work. Resending an invitation " +
                "starts the period again.",
            type = SettingType.INTEGER,
            defaultValue = "7",
            min = 1,
            max = 30,
        ),
        SettingDefinition(
            key = SocietySettingKeys.RESIDENTS_CAN_INVITE,
            group = SettingGroup.MEMBERSHIP,
            label = "Residents can invite to their own flat",
            description = "Owners invite family members and tenants; tenants invite other tenants of their " +
                "household. Off: only the committee and above invite people.",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
        ),
        SettingDefinition(
            key = SocietySettingKeys.RESIDENT_INVITES_NEED_APPROVAL,
            group = SettingGroup.MEMBERSHIP,
            label = "Resident invitations need committee approval",
            description = "On: an invitation sent by a resident works only after a committee member approves " +
                "it. Off: it works straight away.",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
        ),
        SettingDefinition(
            key = SocietySettingKeys.MAX_RESIDENTS_PER_FLAT,
            group = SettingGroup.MEMBERSHIP,
            label = "Most residents per flat",
            description = "Residents of a flat plus its open invitations, for any invitation to that flat. " +
                "0 means no limit.",
            type = SettingType.INTEGER,
            defaultValue = "10",
            min = 0,
            max = 100,
        ),
        SettingDefinition(
            key = SocietySettingKeys.FINANCIAL_YEAR_START_MONTH,
            group = SettingGroup.FINANCE,
            label = "Financial year starts in month",
            description = "1 = January … 12 = December. 4 (April) gives the usual April–March year. " +
                "Voucher numbers restart every financial year.",
            type = SettingType.INTEGER,
            defaultValue = "4",
            min = 1,
            max = 12,
        ),
        SettingDefinition(
            key = SocietySettingKeys.FINANCE_APPROVAL_ABOVE,
            group = SettingGroup.FINANCE,
            label = "Approval needed above (rupees)",
            description = "Expenses, journal entries and refunds above this amount count only after a second " +
                "person approves them. 0 means no approval is needed.",
            type = SettingType.INTEGER,
            defaultValue = "0",
            min = 0,
            max = 1_000_000_000,
        ),
        SettingDefinition(
            key = SocietySettingKeys.RESIDENTS_SEE_FINANCE_SUMMARY,
            group = SettingGroup.FINANCE,
            label = "Residents see the finance summary",
            description = "On: residents see monthly income and expense totals and the cash and bank balance. " +
                "They never see individual entries.",
            type = SettingType.BOOLEAN,
            defaultValue = "false",
        ),
        SettingDefinition(
            key = SocietySettingKeys.RECONCILIATION_MATCH_DAYS,
            group = SettingGroup.FINANCE,
            label = "Bank matching window (days)",
            description = "When reconciling a bank statement, an entry in the books is matched to a bank line of " +
                "the same amount up to this many days apart. 0 means the same day only.",
            type = SettingType.INTEGER,
            defaultValue = "3",
            min = 0,
            max = 15,
        ),
        SettingDefinition(
            key = SocietySettingKeys.POLICY_APPROVAL_REQUIRED,
            group = SettingGroup.POLICIES,
            label = "Policies need approval",
            description = "On: a policy or a change to one is published only after the chairman, secretary or " +
                "an admin approves it. Off: its author publishes it directly.",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
        ),
        SettingDefinition(
            key = SocietySettingKeys.POLICY_SELF_APPROVAL_ALLOWED,
            group = SettingGroup.POLICIES,
            label = "The chairman may approve their own policies",
            description = "The secretary and above always approve and publish their own policies. Off: a policy the " +
                "chairman drafts waits for the secretary or an admin. On (for small committees): the chairman " +
                "approves their own too.",
            type = SettingType.BOOLEAN,
            defaultValue = "false",
        ),
        SettingDefinition(
            key = SocietySettingKeys.POLICY_REMINDER_DAYS,
            group = SettingGroup.POLICIES,
            label = "Days between acknowledgement reminders",
            description = "A flat that hasn't acknowledged a policy is reminded again only after this many days.",
            type = SettingType.INTEGER,
            defaultValue = "7",
            min = 1,
            max = 60,
        ),
        SettingDefinition(
            key = SocietySettingKeys.AGM_NOTICE_DAYS,
            group = SettingGroup.GOVERNANCE,
            label = "AGM notice (days)",
            description = "The notice of an annual general meeting goes out at least this many days before it. " +
                "Sending it later needs a reason, which is kept with the meeting.",
            type = SettingType.INTEGER,
            defaultValue = "14",
            min = 0,
            max = 60,
        ),
        SettingDefinition(
            key = SocietySettingKeys.SGM_NOTICE_DAYS,
            group = SettingGroup.GOVERNANCE,
            label = "Special general meeting notice (days)",
            description = "The shortest notice for a special general meeting; later needs a reason.",
            type = SettingType.INTEGER,
            defaultValue = "7",
            min = 0,
            max = 60,
        ),
        SettingDefinition(
            key = SocietySettingKeys.COMMITTEE_NOTICE_DAYS,
            group = SettingGroup.GOVERNANCE,
            label = "Committee meeting notice (days)",
            description = "The shortest notice for a managing committee meeting; later needs a reason.",
            type = SettingType.INTEGER,
            defaultValue = "2",
            min = 0,
            max = 30,
        ),
        SettingDefinition(
            key = SocietySettingKeys.GENERAL_QUORUM_PERCENT,
            group = SettingGroup.GOVERNANCE,
            label = "General meeting quorum (% of member flats)",
            description = "A general meeting has quorum when this share of member flats is present, or the " +
                "number below, whichever is less.",
            type = SettingType.INTEGER,
            defaultValue = "67",
            min = 1,
            max = 100,
        ),
        SettingDefinition(
            key = SocietySettingKeys.GENERAL_QUORUM_CAP,
            group = SettingGroup.GOVERNANCE,
            label = "General meeting quorum (at most, flats)",
            description = "Quorum never needs more member flats than this. 0 means no cap: only the percentage counts.",
            type = SettingType.INTEGER,
            defaultValue = "20",
            min = 0,
            max = 10_000,
        ),
        SettingDefinition(
            key = SocietySettingKeys.COMMITTEE_QUORUM_PERCENT,
            group = SettingGroup.GOVERNANCE,
            label = "Committee meeting quorum (% of members)",
            description = "A managing committee meeting has quorum when at least this share of its members " +
                "is present (51 = more than half).",
            type = SettingType.INTEGER,
            defaultValue = "51",
            min = 1,
            max = 100,
        ),
        SettingDefinition(
            key = SocietySettingKeys.MEETING_REMINDER_HOURS,
            group = SettingGroup.GOVERNANCE,
            label = "Meeting reminder (hours before)",
            description = "Invitees get a reminder this many hours before a meeting. 0 means no reminder.",
            type = SettingType.INTEGER,
            defaultValue = "24",
            min = 0,
            max = 168,
        ),
        SettingDefinition(
            key = SocietySettingKeys.STAFF_VERIFICATION_REQUIRED,
            group = SettingGroup.STAFF,
            label = "Residents' staff need committee verification",
            description = "On: help a resident adds can't check in at the gate until a committee member checks " +
                "their ID and verifies them. Off: they are verified as soon as they are added.",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
        ),
        SettingDefinition(
            key = SocietySettingKeys.STAFF_ARRIVAL_PUSH_DEFAULT,
            group = SettingGroup.STAFF,
            label = "Arrival notifications on by default",
            description = "Whether a flat is notified when its help checks in and out, for newly linked help. " +
                "Each flat can still turn it on or off per person.",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
        ),
        SettingDefinition(
            key = SocietySettingKeys.STAFF_AUTO_CHECKOUT_TIME,
            group = SettingGroup.STAFF,
            label = "Automatic check-out time",
            description = "Staff still checked in at this time (24-hour, e.g. 23:00) are checked out and marked " +
                "\"auto check-out\". Empty means never.",
            type = SettingType.TEXT,
            defaultValue = "23:00",
            maxLength = 5,
            format = Regex("([01][0-9]|2[0-3]):[0-5][0-9]"),
            formatHint = "a 24-hour time like 23:00, or empty",
        ),
        SettingDefinition(
            key = SocietySettingKeys.MAX_STAFF_PER_FLAT,
            group = SettingGroup.STAFF,
            label = "Most staff per flat",
            description = "How many people may work for one flat at a time. 0 means no limit.",
            type = SettingType.INTEGER,
            defaultValue = "10",
            min = 0,
            max = 100,
        ),
        SettingDefinition(
            key = SocietySettingKeys.MAX_CAR_SLOTS_PER_FLAT,
            group = SettingGroup.PARKING,
            label = "Most car slots per flat",
            description = "Car slots a flat holds plus the car slots it is waiting for. The committee can't allot " +
                "beyond it either. 0 means no limit.",
            type = SettingType.INTEGER,
            defaultValue = "1",
            min = 0,
            max = 20,
        ),
        SettingDefinition(
            key = SocietySettingKeys.MAX_BIKE_SLOTS_PER_FLAT,
            group = SettingGroup.PARKING,
            label = "Most two-wheeler slots per flat",
            description = "Bike slots a flat holds plus the bike slots it is waiting for. 0 means no limit.",
            type = SettingType.INTEGER,
            defaultValue = "2",
            min = 0,
            max = 20,
        ),
        SettingDefinition(
            key = SocietySettingKeys.MAX_VEHICLES_PER_FLAT,
            group = SettingGroup.PARKING,
            label = "Most vehicles per flat",
            description = "Registered vehicles of a flat, approved or waiting for approval. 0 means no limit.",
            type = SettingType.INTEGER,
            defaultValue = "4",
            min = 0,
            max = 50,
        ),
        SettingDefinition(
            key = SocietySettingKeys.VEHICLE_APPROVAL_REQUIRED,
            group = SettingGroup.PARKING,
            label = "Vehicles need committee approval",
            description = "On: a vehicle a resident registers gets its sticker number once a committee member " +
                "approves it. Off: it gets one straight away.",
            type = SettingType.BOOLEAN,
            defaultValue = "true",
        ),
        parkingCharge(SocietySettingKeys.PARKING_CHARGE_CAR_COVERED, "Covered car slot (₹ a month)"),
        parkingCharge(SocietySettingKeys.PARKING_CHARGE_CAR_OPEN, "Open car slot (₹ a month)"),
        parkingCharge(SocietySettingKeys.PARKING_CHARGE_BIKE, "Two-wheeler slot (₹ a month)"),
        parkingCharge(SocietySettingKeys.PARKING_CHARGE_OTHER, "Other vehicle slot (₹ a month)"),
        SettingDefinition(
            key = SocietySettingKeys.FREE_SLOTS_PER_FLAT,
            group = SettingGroup.PARKING,
            label = "Free slots per flat",
            description = "This many of each flat's allotted slots, the cheapest first, aren't charged. 0 means " +
                "every slot is charged.",
            type = SettingType.INTEGER,
            defaultValue = "0",
            min = 0,
            max = 20,
        ),
        SettingDefinition(
            key = SocietySettingKeys.VISITOR_PARKING_HOURS,
            group = SettingGroup.PARKING,
            label = "Visitor parking limit (hours)",
            description = "A visitor parked longer than this: the guards and the flat they came to are told. " +
                "0 means no limit.",
            type = SettingType.INTEGER,
            defaultValue = "4",
            min = 0,
            max = 72,
        ),
        SettingDefinition(
            key = SocietySettingKeys.VISITOR_OVERSTAY_HOURLY_CHARGE,
            group = SettingGroup.PARKING,
            label = "Visitor overstay charge (₹ an hour)",
            description = "For every started hour past the limit, added to the host flat's next maintenance bill " +
                "when the slot is freed. 0 means no charge.",
            type = SettingType.INTEGER,
            defaultValue = "0",
            min = 0,
            max = 10_000,
        ),
        SettingDefinition(
            key = SocietySettingKeys.VIOLATION_FINE_AMOUNT,
            group = SettingGroup.PARKING,
            label = "Suggested wrong-parking fine (₹)",
            description = "Offered when the committee fines a wrong-parking report; they can change it per report. " +
                "The fine goes on the flat's next maintenance bill.",
            type = SettingType.INTEGER,
            defaultValue = "500",
            min = 0,
            max = 100_000,
        ),
        SettingDefinition(
            key = SocietySettingKeys.ONLINE_PAYMENTS_ENABLED,
            group = SettingGroup.ONLINE_PAYMENTS,
            label = "Residents can pay online",
            description = "On: residents see \"Pay online\" on their dues (UPI, card, netbanking) once the society's " +
                "linked account is activated by Razorpay. Off: only offline payments.",
            type = SettingType.BOOLEAN,
            defaultValue = "false",
        ),
        SettingDefinition(
            key = SocietySettingKeys.ONLINE_PAYMENT_FEE_MODE,
            group = SettingGroup.ONLINE_PAYMENTS,
            label = "Who pays the gateway fee",
            description = "SOCIETY_ABSORBS: the resident pays exactly the dues and Razorpay's fee comes out of what " +
                "the society receives. CONVENIENCE_PERCENT / CONVENIENCE_FIXED: the resident pays a convenience fee " +
                "on top (shown before paying) and the society receives the dues in full.",
            type = SettingType.CHOICE,
            defaultValue = "SOCIETY_ABSORBS",
            options = listOf("SOCIETY_ABSORBS", "CONVENIENCE_PERCENT", "CONVENIENCE_FIXED"),
        ),
        SettingDefinition(
            key = SocietySettingKeys.ONLINE_PAYMENT_CONVENIENCE_PERCENT,
            group = SettingGroup.ONLINE_PAYMENTS,
            label = "Convenience fee (% of the amount)",
            description = "With CONVENIENCE_PERCENT: added to what the resident pays, e.g. 2 or 1.95.",
            type = SettingType.TEXT,
            defaultValue = "2",
            maxLength = 5,
            format = Regex("([0-9]|1[0-9])(\\.[0-9]{1,2})?"),
            formatHint = "a percentage from 0 to 19.99, e.g. 2 or 1.95",
        ),
        SettingDefinition(
            key = SocietySettingKeys.ONLINE_PAYMENT_CONVENIENCE_FIXED,
            group = SettingGroup.ONLINE_PAYMENTS,
            label = "Convenience fee (₹ a payment)",
            description = "With CONVENIENCE_FIXED: added to every online payment.",
            type = SettingType.INTEGER,
            defaultValue = "10",
            min = 0,
            max = 1_000,
        ),
        SettingDefinition(
            key = SocietySettingKeys.ONLINE_PAYMENT_MINIMUM,
            group = SettingGroup.ONLINE_PAYMENTS,
            label = "Smallest online payment (₹)",
            description = "A resident may pay part of the dues online, but not less than this (or the whole amount " +
                "if less is owed).",
            type = SettingType.INTEGER,
            defaultValue = "100",
            min = 1,
            max = 100_000,
        ),
    )

    // A slot's monthly charge on the maintenance bill when the slot has none of its own.
    private fun parkingCharge(key: String, label: String) = SettingDefinition(
        key = key,
        group = SettingGroup.PARKING,
        label = label,
        description = "Added to the maintenance bill for each allotted slot of this kind that has no charge of " +
            "its own, for every month of the billing cycle. 0 means free.",
        type = SettingType.INTEGER,
        defaultValue = "0",
        min = 0,
        max = 100_000,
    )

    private val byKey = all.associateBy { it.key }

    init {
        require(byKey.size == all.size) { "Duplicate society setting keys" }
    }

    fun find(key: String): SettingDefinition? = byKey[key]

    fun get(key: String): SettingDefinition = byKey[key] ?: throw IllegalArgumentException("Unknown setting: $key")
}
