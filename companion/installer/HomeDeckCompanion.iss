; HomeDeckCompanionSetup-<version>.exe: installs the companion for this Windows user (no admin needed),
; adds it to the Start menu and, if chosen, to startup, and lets the Echo Show through Windows Firewall.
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
Name: firewall; Description: "Let the Echo Show reach this PC through Windows Firewall (Windows asks once)"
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
; Port 8765 from private ranges only, on every network profile, so a network marked Public still works.
; Only this step needs admin; Windows asks for it once.
Filename: "{sys}\cmd.exe"; \
  Parameters: "/c netsh advfirewall firewall delete rule name=""HomeDeck Companion"" >nul & netsh advfirewall firewall delete rule name=all dir=in program=""{app}\homedeck-companion.exe"" >nul & netsh advfirewall firewall add rule name=""HomeDeck Companion"" dir=in action=allow program=""{app}\homedeck-companion.exe"" protocol=TCP localport=8765 remoteip=LocalSubnet,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16 profile=any"; \
  Verb: runas; Flags: shellexec runhidden waituntilterminated; Tasks: firewall; StatusMsg: "Letting the Echo Show through Windows Firewall..."
Filename: "{app}\homedeck-companion.exe"; Description: "Open HomeDeck Companion"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/f /im homedeck-companion.exe"; Flags: runhidden; RunOnceId: "StopCompanion"
Filename: "{sys}\cmd.exe"; Parameters: "/c netsh advfirewall firewall delete rule name=""HomeDeck Companion"""; \
  Verb: runas; Flags: shellexec runhidden waituntilterminated; Tasks: firewall; RunOnceId: "RemoveFirewallRule"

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
