import MessenfeurCore

/// An event in the conversation, in the person's language: who did it, then what.
enum EventText {
    /// The core's codes for previews.
    static let kinds: [String: EventKindRecord] = [
        "joined_service": .joinedService, "group_created": .groupCreated, "members_added": .membersAdded,
        "member_joined": .memberJoined, "member_left": .memberLeft, "member_removed": .memberRemoved,
        "title_changed": .titleChanged, "photo_changed": .photoChanged, "photo_removed": .photoRemoved,
        "description_changed": .descriptionChanged, "message_pinned": .messagePinned, "screenshot_taken": .screenshotTaken,
        "timer_changed": .timerChanged, "group_call_started": .groupCallStarted, "group_call_ended": .groupCallEnded,
        "admins_added": .adminsAdded, "admins_removed": .adminsRemoved, "gift": .gift, "group_upgraded": .groupUpgraded,
        "number_changed": .numberChanged, "safety_number_changed": .safetyNumberChanged, "other": .other,
    ]

    static func describe(kind: EventKindRecord, actor: String?, mine: Bool, people: [String], value: String?, service: ServiceKind?) -> String {
        if kind == .other, let value, !value.isEmpty { return value }
        let what = phrase(kind: kind, people: people.joined(separator: ", "), value: value ?? "", service: service)
        let who = mine ? String(localized: "You") : (actor ?? "")
        return who.isEmpty ? what : "\(who) · \(what)"
    }

    private static func phrase(kind: EventKindRecord, people: String, value: String, service: ServiceKind?) -> String {
        switch kind {
        case .joinedService: String(localized: "Joined \(service.map { String(localized: $0.name) } ?? "")")
        case .groupCreated: value.isEmpty ? String(localized: "Group created") : String(localized: "Group “\(value)” created")
        case .membersAdded: String(localized: "Added \(people)")
        case .memberJoined: String(localized: "Joined the group")
        case .memberLeft: String(localized: "Left the group")
        case .memberRemoved: String(localized: "Removed \(people)")
        case .titleChanged: String(localized: "Group renamed “\(value)”")
        case .photoChanged: String(localized: "Group photo changed")
        case .photoRemoved: String(localized: "Group photo removed")
        case .descriptionChanged: String(localized: "Description changed")
        case .messagePinned: String(localized: "Message pinned")
        case .screenshotTaken: String(localized: "Screenshot taken")
        case .timerChanged: (Int(value) ?? 0) > 0 ? String(localized: "Disappearing messages on") : String(localized: "Disappearing messages off")
        case .groupCallStarted: String(localized: "Group call started")
        case .groupCallEnded: String(localized: "Group call ended")
        case .adminsAdded: String(localized: "New admin: \(people)")
        case .adminsRemoved: String(localized: "No longer admin: \(people)")
        case .gift: String(localized: "Gift")
        case .groupUpgraded: String(localized: "Group upgraded")
        case .numberChanged: String(localized: "Number changed")
        case .safetyNumberChanged: String(localized: "Safety number changed")
        case .other: String(localized: "Conversation updated")
        }
    }
}
