//! Android UniFFI 原生库绑定导出（产物为 libmelocap_core.so）。

uniffi::setup_scaffolding!();

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct FfiCoreInfo {
    pub engine_name: String,
    pub version: String,
    pub protocol_version: u32,
    pub capabilities: Vec<String>,
}

impl From<melocap_core::CoreInfo> for FfiCoreInfo {
    fn from(info: melocap_core::CoreInfo) -> Self {
        Self {
            engine_name: info.engine_name,
            version: info.version,
            protocol_version: info.protocol_version,
            capabilities: info.capabilities,
        }
    }
}

#[uniffi::export]
pub fn core_info() -> FfiCoreInfo {
    melocap_core::core_info().into()
}

#[uniffi::export]
pub fn ping(message: String) -> String {
    melocap_core::ping(&message)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ffi_core_info_matches_core() {
        let info = core_info();
        assert_eq!(info.engine_name, melocap_core::ENGINE_NAME);
        assert_eq!(info.protocol_version, melocap_core::PROTOCOL_VERSION);
        assert_eq!(ping("android".to_string()), "pong:android");
    }
}
