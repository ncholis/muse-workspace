use crate::{
    model::{Account, Group, Prompt, Skill},
    random,
};
use aes_gcm::{aead::Aead, Aes256Gcm, KeyInit, Nonce};
use argon2::{Algorithm, Argon2, Params, Version};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

pub const MIN_PASSPHRASE: usize = 12;

// Susunan file: MAGIC, salt 16 byte, nonce 12 byte, ciphertext.
const MAGIC: &[u8; 5] = b"MWB1\n";
/// Buatan aplikasi Android. Susunannya sama, tetapi kuncinya PBKDF2 karena Android tidak menyediakan Argon2.
const ANDROID_MAGIC: &[u8; 5] = b"MWB2\n";
const SALT_END: usize = MAGIC.len() + 16;
const NONCE_END: usize = SALT_END + 12;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct SavedCookie {
    pub name: String,
    pub value: String,
    pub domain: String,
    pub path: String,
    pub secure: bool,
    pub http_only: bool,
    /// Detik Unix; `None` untuk cookie sesi.
    pub expires: Option<i64>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Backup {
    pub accounts: Vec<Account>,
    pub skills: Vec<Skill>,
    /// Tidak ada di backup lama.
    #[serde(default)]
    pub prompts: Vec<Prompt>,
    /// Tidak ada di backup lama.
    #[serde(default)]
    pub groups: Vec<Group>,
    /// Kuncinya ID akun.
    pub cookies: BTreeMap<String, Vec<SavedCookie>>,
}

#[derive(Debug, PartialEq, thiserror::Error)]
pub enum BackupError {
    #[error("kata sandi minimal {MIN_PASSPHRASE} karakter")]
    ShortPassphrase,
    #[error("bukan file backup muse-workspace")]
    BadFormat,
    #[error("kata sandi salah atau file rusak")]
    WrongPassphrase,
}

pub fn seal(backup: &Backup, pass: &str) -> Result<Vec<u8>, BackupError> {
    if pass.chars().count() < MIN_PASSPHRASE {
        return Err(BackupError::ShortPassphrase);
    }
    let (salt, nonce) = (random::<16>(), random::<12>());
    let plain = serde_json::to_vec(backup).expect("backup selalu bisa ditulis sebagai JSON");
    let sealed = cipher(pass, &salt)
        .encrypt(Nonce::from_slice(&nonce), plain.as_slice())
        .expect("backup jauh di bawah batas AES-GCM");
    Ok([MAGIC.as_slice(), &salt, &nonce, &sealed].concat())
}

/// PBKDF2-HMAC-SHA256, sama dengan `sealMove` di aplikasi Android.
fn android_cipher(pass: &str, salt: &[u8]) -> Aes256Gcm {
    let key: [u8; 32] = pbkdf2::pbkdf2_hmac_array::<sha2::Sha256, 32>(pass.as_bytes(), salt, 600_000);
    Aes256Gcm::new(&key.into())
}

/// Argon2id 64 MiB, 3 iterasi, 1 jalur.
fn cipher(pass: &str, salt: &[u8]) -> Aes256Gcm {
    let params = Params::new(64 * 1024, 3, 1, Some(32)).expect("parameter Argon2 tetap dan sah");
    let mut key = [0u8; 32];
    Argon2::new(Algorithm::Argon2id, Version::V0x13, params)
        .hash_password_into(pass.as_bytes(), salt, &mut key)
        .expect("panjang salt dan kunci tetap dan sah");
    Aes256Gcm::new(&key.into())
}

pub fn open(bytes: &[u8], pass: &str) -> Result<Backup, BackupError> {
    let android = bytes.starts_with(ANDROID_MAGIC);
    if !(android || bytes.starts_with(MAGIC)) || bytes.len() < NONCE_END {
        return Err(BackupError::BadFormat);
    }
    let salt = &bytes[MAGIC.len()..SALT_END];
    let cipher = if android { android_cipher(pass, salt) } else { cipher(pass, salt) };
    let plain = cipher
        .decrypt(Nonce::from_slice(&bytes[SALT_END..NONCE_END]), &bytes[NONCE_END..])
        .map_err(|_| BackupError::WrongPassphrase)?;
    serde_json::from_slice(&plain).map_err(|_| BackupError::BadFormat)
}

#[cfg(test)]
mod tests {
    use super::*;

    const PASS: &str = "kata sandi panjang";

    fn sample() -> Backup {
        let cookie = SavedCookie { name: "sid".into(), value: "rahasia-sekali".into(), ..Default::default() };
        Backup {
            accounts: vec![Account { id: "a".into(), ..Default::default() }],
            cookies: BTreeMap::from([("a".into(), vec![cookie])]),
            ..Default::default()
        }
    }

    #[test]
    fn round_trip() {
        let bytes = seal(&sample(), PASS).unwrap();
        assert!(!bytes.windows(14).any(|w| w == b"rahasia-sekali"));
        assert_eq!(open(&bytes, PASS).unwrap(), sample());
    }

    #[test]
    fn old_backup_without_groups_opens() {
        let old: Backup = serde_json::from_str(r#"{"accounts":[],"skills":[],"cookies":{}}"#).unwrap();
        assert_eq!(old, Backup::default());
    }

    #[test]
    fn android_file_opens() {
        let file = include_bytes!("../testdata/pindah-android.mwb");
        let expected: Backup = serde_json::from_str(include_str!("../testdata/pindah-android.json")).unwrap();
        assert_eq!(open(file, "kata sandi é panjang").unwrap(), expected);
        assert_eq!(expected.cookies["a1"][0].expires, Some(1_893_456_000));
        assert_eq!(open(file, "kata sandi lainnya"), Err(BackupError::WrongPassphrase));
        assert_eq!(open(&file[..20], PASS), Err(BackupError::BadFormat));
    }

    #[test]
    fn wrong_passphrase_errors() {
        let bytes = seal(&sample(), PASS).unwrap();
        assert_eq!(open(&bytes, "kata sandi lainnya"), Err(BackupError::WrongPassphrase));
    }

    #[test]
    fn tampered_byte_errors() {
        let bytes = seal(&sample(), PASS).unwrap();
        for i in [5, 21, bytes.len() - 1] {
            let mut bad = bytes.clone();
            bad[i] ^= 1;
            assert_eq!(open(&bad, PASS), Err(BackupError::WrongPassphrase));
        }
        assert_eq!(open(b"bukan backup", PASS), Err(BackupError::BadFormat));
        assert_eq!(open(&bytes[..20], PASS), Err(BackupError::BadFormat));
    }

    #[test]
    fn short_passphrase_errors() {
        assert_eq!(seal(&sample(), "pendek"), Err(BackupError::ShortPassphrase));
    }
}
