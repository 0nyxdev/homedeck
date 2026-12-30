; HomeDeckCompanionSetup-<version>.exe: installs the companion for this Windows user (no admin needed),
; and adds it to the Start menu and, if chosen, to startup. It connects to the Echo Show, not the other way round, so
; it needs no firewall rule.
; Built by the Release workflow:  ISCC /DVersion=2026.12.1 /DExe=C:\path\homedeck-companion.exe HomeDeckCompanion.iss

#ifndef Version
  #define Version "dev"
#endif
#ifndef Exe
  #define Exe "..\target\release\homedeck-companion.exe"
#endif

[Setup]
AppId={{59617EAB-93C4-4012-9575-2BC9F682A963}
AppName=HomeDeck Companion
AppVersion={#Version}
AppVerName=HomeDeck Companion {#Version}
AppPublisher=HomeDeck
; Per-user, so the companion can update itself in place without asking for admin.
PrivilegesRequired=lowest
DefaultDirName={localappdata}\Programs\HomeDeck Companion
DisableDirPage=yes
DisableProgramGroupPage=yes
DisableReadyPage=yes
OutputDir=..\..
OutputBaseFilename=HomeDeckCompanionSetup-{#Version}
SetupIconFile=..\assets\icon.ico
UninstallDisplayIcon={app}\homedeck-companion.exe
UninstallDisplayName=HomeDeck Companion
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
; The running companion is closed in PrepareToInstall, so no Restart Manager dialog.
CloseApplications=no

[Tasks]
Name: autostart; Description: "Start with Windows, in the tray"
Name: desktopicon; Description: "Desktop shortcut"; Flags: unchecked

[Files]
Source: "{#Exe}"; DestDir: "{app}"; DestName: "homedeck-companion.exe"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\HomeDeck Companion"; Filename: "{app}\homedeck-companion.exe"
Name: "{autodesktop}\HomeDeck Companion"; Filename: "{app}\homedeck-companion.exe"; Tasks: desktopicon

[Registry]
; The same entry the companion's own "Start with Windows" switch writes, so the two stay in step.
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "HomeDeck Companion"; \
  ValueData: """{app}\homedeck-companion.exe"" --minimized"; Tasks: autostart; Flags: uninsdeletevalue

[Run]
Filename: "{app}\homedeck-companion.exe"; Description: "Open HomeDeck Companion"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/f /im homedeck-companion.exe"; Flags: runhidden; RunOnceId: "StopCompanion"
; Versions up to 2026.12.68 added a firewall rule. Their own uninstall entries, which upgrades keep, remove it.

[Code]
// An upgrade replaces the exe, so close the running companion first; the last page can reopen it.
function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: Integer;
begin
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/f /im homedeck-companion.exe', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Sleep(500);
  Result := '';
end;

// Takes the "Echo Show" speaker with it, if it was added. Steam's driver and its own speaker stay.
procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var
  Code: Integer;
begin
  if (CurUninstallStep = usUninstall) and RegKeyExists(HKLM, 'SYSTEM\CurrentControlSet\Enum\ROOT\HOMEDECKSPEAKER\0000') then
    ShellExec('runas', ExpandConstant('{app}\homedeck-companion.exe'), '--remove-speaker', '', SW_HIDE, ewWaitUntilTerminated, Code);
end;
