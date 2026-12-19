; Installs Dona Mail for the current Windows user, without administrator rights.
#ifndef AppVersion
  #define AppVersion "0.0"
#endif

[Setup]
AppId={{7E0C5B3A-6F2D-4C9B-9B1E-2D7A4F8C1A90}
AppName=Dona Mail
AppVersion={#AppVersion}
AppPublisher=Donatek
AppPublisherURL=https://github.com/ma-kahar/dona-mail
AppSupportURL=https://github.com/ma-kahar/dona-mail/issues
AppUpdatesURL=https://github.com/ma-kahar/dona-mail/releases
VersionInfoVersion={#AppVersion}
VersionInfoDescription=Dona Mail Setup
LicenseFile=..\LICENSE
DefaultDirName={autopf}\Dona Mail
DefaultGroupName=Dona Mail
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.17763
; the app holds this while it runs, so setup asks for it to be closed first
AppMutex=DonaMailRunning
SetupIconFile=..\assets\dona.ico
UninstallDisplayIcon={app}\DonaMail.exe
OutputDir=..\dist
OutputBaseFilename=DonaMail-Setup-{#AppVersion}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern

[Tasks]
Name: "desktopicon"; Description: "Create a &desktop shortcut"

[InstallDelete]
; libraries left from an older version
Type: filesandordirs; Name: "{app}\_internal"

[Files]
Source: "..\dist\DonaMail\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\Dona Mail"; Filename: "{app}\DonaMail.exe"; AppUserModelID: "DonaMobility.DonaMail"
Name: "{autodesktop}\Dona Mail"; Filename: "{app}\DonaMail.exe"; Tasks: desktopicon; AppUserModelID: "DonaMobility.DonaMail"

[Run]
Filename: "{app}\DonaMail.exe"; Description: "Start Dona Mail"; Flags: nowait postinstall skipifsilent
