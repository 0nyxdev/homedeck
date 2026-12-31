//! Which network cards the Show can wake this PC through.

use windows::Win32::NetworkManagement::IpHelper::{FreeMibTable, GetIfTable2, MIB_IF_ROW2, MIB_IF_TABLE2};

const ETHERNET: u32 = 6;
const WIFI: u32 = 71;
/// One of several flags in `InterfaceAndOperStatusFlags`: a real card, not Hyper-V's or a VPN's.
const HARDWARE: u8 = 1;

/// Every real card's address, cabled first, plugged in or not: the one in use may be a card that can't wake a PC.
pub fn macs() -> Vec<String> {
    let mut table: *mut MIB_IF_TABLE2 = std::ptr::null_mut();
    // SAFETY: on success Windows hands over a table of NumEntries rows, valid until it is freed below.
    let mut cards: Vec<(u32, String)> = unsafe {
        if GetIfTable2(&mut table).0 != 0 || table.is_null() {
            return Vec::new();
        }
        let first = std::ptr::addr_of!((*table).Table).cast::<MIB_IF_ROW2>();
        let rows = std::slice::from_raw_parts(first, (*table).NumEntries as usize);
        let cards = rows.iter().filter(|r| r.InterfaceAndOperStatusFlags._bitfield & HARDWARE != 0).filter_map(card).collect();
        FreeMibTable(table.cast());
        cards
    };
    cards.sort();
    cards.dedup();
    cards.truncate(8);
    cards.into_iter().map(|(_, mac)| mac).collect()
}

fn card(row: &MIB_IF_ROW2) -> Option<(u32, String)> {
    let mac = row.PhysicalAddress.get(..row.PhysicalAddressLength as usize)?;
    (matches!(row.Type, ETHERNET | WIFI) && mac.len() == 6 && mac.iter().any(|b| *b != 0))
        .then(|| (row.Type, mac.iter().map(|b| format!("{b:02x}")).collect::<Vec<_>>().join(":")))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_real_cards_with_an_address() {
        let mut row = MIB_IF_ROW2 { Type: ETHERNET, PhysicalAddressLength: 6, ..Default::default() };
        assert_eq!(card(&row), None, "an all-zero address");
        row.PhysicalAddress[..6].copy_from_slice(&[2, 0, 0x5e, 0x10, 0, 0xff]);
        assert_eq!(card(&row), Some((ETHERNET, "02:00:5e:10:00:ff".into())));
        assert_eq!(card(&MIB_IF_ROW2 { Type: 131, ..row }), None, "a tunnel");
        assert_eq!(card(&MIB_IF_ROW2 { PhysicalAddressLength: 8, ..row }), None);
        assert!(macs().iter().all(|m| m.len() == 17), "reads this PC's own table");
    }
}
