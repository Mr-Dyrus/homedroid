use crate::http::{invalid, Address};
use serde::{Deserialize, Serialize};
use std::{
    fs,
    io::{self, Write},
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering},
};
#[derive(Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default, deny_unknown_fields)]
pub struct Config {
    pub address: String,
    pub token: String,
    pub computer_id: String,
    pub phone: String,
    pub phone_id: String,
    pub allow_commands: bool,
    /// With commands allowed: ask here before each one starts a process (default on).
    pub ask_before_commands: bool,
    pub camera_presets: std::collections::BTreeMap<String, serde_json::Value>,
}
impl Default for Config {
    fn default() -> Self {
        Self {
            address: String::new(),
            token: String::new(),
            computer_id: String::new(),
            phone: String::new(),
            phone_id: String::new(),
            allow_commands: false,
            ask_before_commands: true,
            camera_presets: Default::default(),
        }
    }
}
impl Config {
    pub fn path() -> io::Result<PathBuf> {
        #[cfg(windows)]
        {
            Ok(PathBuf::from(
                std::env::var_os("APPDATA").ok_or_else(|| invalid("APPDATA is unset"))?,
            )
            .join("Homedroid/desktop.json"))
        }
        #[cfg(not(windows))]
        {
            let root = std::env::var_os("XDG_CONFIG_HOME")
                .map(PathBuf::from)
                .or_else(|| std::env::var_os("HOME").map(|p| PathBuf::from(p).join(".config")))
                .ok_or_else(|| invalid("HOME is unset"))?;
            Ok(root.join("homedroid-desktop/config.json"))
        }
    }
    pub fn parse(s: &str) -> io::Result<Self> {
        let c: Self =
            serde_json::from_str(s).map_err(|e| invalid(format!("Invalid config: {e}")))?;
        c.validate()?;
        Ok(c)
    }
    pub fn validate(&self) -> io::Result<()> {
        if !self.address.is_empty() {
            Address::parse(&self.address)?;
        }
        if !self.token.is_empty()
            && (self.token.len() != 64
                || !self.token.bytes().all(|c| c.is_ascii_hexdigit())
                || self.address.is_empty())
        {
            return Err(invalid("invalid pairing credentials"));
        }
        if self.camera_presets.len() > 32 {
            return Err(invalid("at most 32 camera presets"));
        }
        for (name, settings) in &self.camera_presets {
            if name.trim().is_empty() || name.len() > 80 {
                return Err(invalid("preset name must be 1–80 bytes"));
            }
            crate::controls::validate(settings)?;
            if settings.get("x").is_some() || settings.get("reset").is_some() {
                return Err(invalid("presets cannot contain transient controls"));
            }
        }
        Ok(())
    }
    pub fn load() -> io::Result<Self> {
        match fs::read_to_string(Self::path()?) {
            Ok(s) => Self::parse(&s),
            Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(Self::default()),
            Err(e) => Err(e),
        }
    }
    pub fn save(&self) -> io::Result<()> {
        self.save_to(&Self::path()?)
    }
    fn save_to(&self, p: &Path) -> io::Result<()> {
        self.validate()?;
        let parent = p.parent().ok_or_else(|| invalid("invalid config path"))?;
        fs::create_dir_all(parent)?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            fs::set_permissions(parent, fs::Permissions::from_mode(0o700))?;
        }
        // A stale file from a killed writer must not prevent future saves. Exclusive creation
        // also prevents concurrent processes from sharing a staging file.
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let (tmp, mut f) = loop {
            let n = NEXT.fetch_add(1, Ordering::Relaxed);
            let tmp = p.with_extension(format!("json.{}.{n}.tmp", std::process::id()));
            let mut opts = fs::OpenOptions::new();
            opts.write(true).create_new(true);
            #[cfg(unix)]
            {
                use std::os::unix::fs::OpenOptionsExt;
                opts.mode(0o600);
            }
            match opts.open(&tmp) {
                Ok(f) => break (tmp, f),
                Err(e) if e.kind() == io::ErrorKind::AlreadyExists => continue,
                Err(e) => return Err(e),
            }
        };
        let result = (|| {
            f.write_all(serde_json::to_string_pretty(self)?.as_bytes())?;
            f.sync_all()?;
            drop(f);
            replace(&tmp, p)?;
            #[cfg(unix)]
            fs::File::open(parent)?.sync_all()?;
            Ok(())
        })();
        if result.is_err() {
            let _ = fs::remove_file(tmp);
        }
        result
    }
}
/// Replace without deleting the previous configuration first, on every supported OS.
fn replace(from: &Path, to: &Path) -> io::Result<()> {
    #[cfg(not(windows))]
    {
        fs::rename(from, to)
    }
    #[cfg(windows)]
    {
        use std::os::windows::ffi::OsStrExt;
        use windows::{
            core::PCWSTR,
            Win32::Storage::FileSystem::{
                MoveFileExW, MOVEFILE_REPLACE_EXISTING, MOVEFILE_WRITE_THROUGH,
            },
        };
        let from: Vec<u16> = from.as_os_str().encode_wide().chain(Some(0)).collect();
        let to: Vec<u16> = to.as_os_str().encode_wide().chain(Some(0)).collect();
        unsafe {
            MoveFileExW(
                PCWSTR(from.as_ptr()),
                PCWSTR(to.as_ptr()),
                MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH,
            )
        }
        .map_err(|e| io::Error::other(e.to_string()))
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn saves_replace_existing_config_and_ignore_stale_temporary_files() {
        let dir = std::env::temp_dir().join(format!(
            "hd-config-{}-{}",
            std::process::id(),
            crate::app::now()
        ));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("config.json");
        let stale = path.with_extension("json.tmp");
        fs::write(&stale, "interrupted save").unwrap();
        let mut c = Config::default();
        c.save_to(&path).unwrap();
        c.allow_commands = true;
        c.save_to(&path).unwrap();
        assert!(
            Config::parse(&fs::read_to_string(&path).unwrap())
                .unwrap()
                .allow_commands
        );
        assert_eq!(fs::read_to_string(stale).unwrap(), "interrupted save");
        // A failed replacement must leave the old destination intact.
        let blocked = dir.join("directory.json");
        fs::create_dir(&blocked).unwrap();
        fs::write(blocked.join("keep"), "original").unwrap();
        assert!(c.save_to(&blocked).is_err());
        assert_eq!(
            fs::read_to_string(blocked.join("keep")).unwrap(),
            "original"
        );
        assert_eq!(fs::read_dir(&dir).unwrap().count(), 3);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            assert_eq!(
                fs::metadata(&path).unwrap().permissions().mode() & 0o777,
                0o600
            );
        }
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn defaults_and_validation() {
        assert!(!Config::parse("{}").unwrap().allow_commands);
        assert!(
            Config::parse(r#"{"allowCommands":true}"#)
                .unwrap()
                .allow_commands
        );
        assert!(Config::parse("{}").unwrap().ask_before_commands);
        assert!(
            !Config::parse(r#"{"askBeforeCommands":false}"#)
                .unwrap()
                .ask_before_commands
        );
        assert!(Config::parse(r#"{"token":"oops"}"#).is_err());
        assert!(Config::parse(r#"{"allowCommand":true}"#).is_err());
    }
}
