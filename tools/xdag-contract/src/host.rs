use std::collections::BTreeMap;

/// In-memory stand-in for the `xdag.*` imports a unit test needs.
#[derive(Default)]
pub struct Host {
    storage: BTreeMap<Vec<u8>, Vec<u8>>,
    pub caller: [u8; 20],
    pub dst_chain: [u8; 20],
    pub dst_contract: [u8; 20],
    pub selector: i32,
    pub input: Vec<u8>,
    pub value: u64,
    pub returns: Vec<u8>,
    pub events: Vec<Vec<u8>>,
    pub outbox: Vec<Outbox>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Outbox {
    pub dst_chain: [u8; 20],
    pub contract: [u8; 20],
    pub selector: i32,
    pub args: Vec<u8>,
    pub value: u64,
}

impl Host {
    pub fn storage_get(&self, key: &[u8]) -> Option<&[u8]> {
        self.storage.get(key).map(Vec::as_slice)
    }

    pub fn storage_set(&mut self, key: &[u8], value: &[u8]) {
        self.storage.insert(key.to_vec(), value.to_vec());
    }

    pub fn storage_remove(&mut self, key: &[u8]) {
        self.storage.remove(key);
    }

    pub fn emit(&mut self, body: Vec<u8>) {
        self.events.push(body);
    }

    pub fn send(&mut self, dst_chain: [u8; 20], contract: [u8; 20], selector: i32, args: Vec<u8>, value: u64) {
        self.outbox.push(Outbox { dst_chain, contract, selector, args, value });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn storage_round_trips_and_remove_drops_the_key() {
        let mut host = Host::default();
        assert!(host.storage_get(b"k").is_none());
        host.storage_set(b"k", b"v");
        assert_eq!(host.storage_get(b"k"), Some(&b"v"[..]));
        host.storage_set(b"k", b"w");
        assert_eq!(host.storage_get(b"k"), Some(&b"w"[..]));
        host.storage_remove(b"k");
        assert!(host.storage_get(b"k").is_none());
        host.storage_remove(b"k");
    }

    #[test]
    fn emit_and_send_keep_insertion_order() {
        let mut host = Host::default();
        host.emit(vec![1]);
        host.emit(vec![2, 3]);
        host.send([1; 20], [2; 20], 7, vec![9], 3);
        host.send([3; 20], [4; 20], 8, vec![], 0);
        assert_eq!(host.events, vec![vec![1], vec![2, 3]]);
        assert_eq!(host.outbox.len(), 2);
        assert_eq!(host.outbox[0].selector, 7);
        assert_eq!(host.outbox[0].args, vec![9]);
        assert_eq!(host.outbox[0].value, 3);
        assert_eq!(host.outbox[1].dst_chain, [3; 20]);
        assert_eq!(host.outbox[1].contract, [4; 20]);
    }
}
