use crate::Service;

/// Identifies an account: the service and the account's own id in that service.
///
/// Its text form, `service:id`, is the storage key. Ids are kept as text because services
/// hand out 64-bit and larger identifiers that must keep their exact value.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct AccountId {
    service: Service,
    local: String,
}

impl AccountId {
    pub fn new(service: Service, local: impl Into<String>) -> AccountId {
        AccountId { service, local: local.into() }
    }

    pub fn service(&self) -> Service {
        self.service
    }

    pub fn local(&self) -> &str {
        &self.local
    }

    pub fn parse(text: &str) -> Option<AccountId> {
        let (code, local) = text.split_once(':')?;
        if local.is_empty() {
            return None;
        }
        Some(AccountId::new(Service::from_code(code)?, local))
    }
}

impl std::fmt::Display for AccountId {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "{}:{}", self.service.code(), self.local)
    }
}

/// A conversation inside an account, by the id the service gives it.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct ConversationKey {
    pub account: AccountId,
    pub remote_id: String,
}

impl ConversationKey {
    pub fn new(account: AccountId, remote_id: impl Into<String>) -> ConversationKey {
        ConversationKey { account, remote_id: remote_id.into() }
    }

    pub fn service(&self) -> Service {
        self.account.service()
    }
}

/// Local identifier of a message, created on this device. It never leaves the device and
/// stays the same when the service later assigns its own id.
#[derive(Debug, Clone, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct MessageId(pub String);

impl MessageId {
    pub fn as_str(&self) -> &str {
        &self.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn account_id_round_trips_and_keeps_colons_in_local_part() {
        let id = AccountId::new(Service::Signal, "+33600000000:2");
        assert_eq!(id.to_string(), "signal:+33600000000:2");
        assert_eq!(AccountId::parse(&id.to_string()), Some(id));
        assert_eq!(AccountId::parse("signal:"), None);
        assert_eq!(AccountId::parse("unknown:1"), None);
    }
}
