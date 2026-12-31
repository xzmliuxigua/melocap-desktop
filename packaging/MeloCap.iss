; 本文件必须保存为 UTF-8 with BOM，避免 Inno Setup 6 误读中文。
#ifndef AppVersion
  #define AppVersion "2.0"
#endif
#ifndef WinVersion
  #define WinVersion "2.0.0.0"
#endif
#ifndef StageDir
  #define StageDir "..\build\packaging\stage\MeloCap"
#endif
#ifndef OutDir
  #define OutDir "..\dist"
#endif

[Setup]
AppId={{A8F3D2C1-6B4E-4C9A-9E12-7F5D3A8C1B4E}
AppName=西瓜录制 MeloCap
AppVersion={#AppVersion}
AppVerName=西瓜录制 MeloCap {#AppVersion}
AppPublisher=MeloCap
DefaultDirName={autopf}\MeloCap
DefaultGroupName=西瓜录制 MeloCap
DisableDirPage=no
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
Compression=lzma2/fast
SolidCompression=yes
WizardStyle=modern
SetupIconFile=melocap.ico
UninstallDisplayIcon={app}\MeloCap.exe
UninstallDisplayName=西瓜录制 MeloCap
OutputDir={#OutDir}
OutputBaseFilename=MeloCap-Setup-{#AppVersion}-x64
CloseApplications=yes
CloseApplicationsFilter=*.exe
RestartApplications=no
VersionInfoVersion={#WinVersion}
VersionInfoProductName=西瓜录制 MeloCap
VersionInfoDescription=西瓜录制 MeloCap 安装程序

[Languages]
Name: "chinesesimplified"; MessagesFile: "compiler:Languages\ChineseSimplified.isl"

[Tasks]
Name: "desktopicon"; Description: "创建桌面快捷方式(&D)"; GroupDescription: "附加快捷方式:"

[Files]
Source: "{#StageDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\西瓜录制 MeloCap"; Filename: "{app}\MeloCap.exe"; WorkingDir: "{app}"
Name: "{autoprograms}\卸载 西瓜录制 MeloCap"; Filename: "{uninstallexe}"
Name: "{autodesktop}\西瓜录制 MeloCap"; Filename: "{app}\MeloCap.exe"; WorkingDir: "{app}"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueName: "MeloCap"; Flags: uninsdeletevalue dontcreatekey

[Run]
Filename: "{app}\MeloCap.exe"; Description: "立即启动 西瓜录制 MeloCap"; Flags: nowait postinstall skipifsilent

; 不使用 [InstallDelete] / [UninstallDelete]，不触碰用户 .liverec 配置与录制目录。
