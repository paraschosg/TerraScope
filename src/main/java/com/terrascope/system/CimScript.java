package com.terrascope.system;

import com.terrascope.scan.net.CommandRunner;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * The read-only Windows PowerShell 5.1 script that asks Windows Management Instrumentation (CIM)
 * and the registry what this computer is, and prints one JSON object. It only reads: every command
 * in it is a {@code Get-*} query of the local machine. It needs no administrator rights; what
 * Windows withholds from a standard user is simply missing.
 *
 * <p>The script travels as {@code -EncodedCommand} (UTF-16LE, Base64) in an argument list, so no
 * command shell interprets any part of it. Output is UTF-8 whatever the console code page.
 */
final class CimScript {

    /** Every key of the printed object; {@link CimReader} reads these. */
    static final String SCRIPT = """
            $ErrorActionPreference = 'SilentlyContinue'
            $ProgressPreference = 'SilentlyContinue'
            [Console]::OutputEncoding = [Text.Encoding]::UTF8
            Remove-TypeData System.Array
            function D($v) { if ($v) { ([datetime]$v).ToUniversalTime().ToString('o') } else { $null } }
            function All($class) { @(Get-CimInstance -ClassName $class) }
            function Text($codes) { if ($codes) { (-join [char[]]($codes | Where-Object { $_ -ne 0 })).Trim() } else { $null } }
            $os = Get-CimInstance Win32_OperatingSystem
            $cs = Get-CimInstance Win32_ComputerSystem
            $cv = Get-ItemProperty 'HKLM:\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion'
            $bios = Get-CimInstance Win32_BIOS
            $board = Get-CimInstance Win32_BaseBoard
            $product = Get-CimInstance Win32_ComputerSystemProduct
            $slots = (@(Get-CimInstance Win32_PhysicalMemoryArray) | Measure-Object MemoryDevices -Sum).Sum
            $configs = @{}
            foreach ($c in All Win32_NetworkAdapterConfiguration) { $configs[[string]$c.InterfaceIndex] = $c }
            $vram = @{}
            Get-ItemProperty 'HKLM:\\SYSTEM\\CurrentControlSet\\Control\\Class\\{4d36e968-e325-11ce-bfc1-08002be10318}\\0*' |
                ForEach-Object { if ($_.'HardwareInformation.qwMemorySize') { $vram[[string]$_.DriverDesc] = [uint64]$_.'HardwareInformation.qwMemorySize' } }
            $uac = (Get-ItemProperty 'HKLM:\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Policies\\System').EnableLUA
            $secureBoot = (Get-ItemProperty 'HKLM:\\SYSTEM\\CurrentControlSet\\Control\\SecureBoot\\State').UEFISecureBootEnabled
            $defender = Get-CimInstance -Namespace root/Microsoft/Windows/Defender -ClassName MSFT_MpComputerStatus
            $policy = 'HKLM:\\SYSTEM\\CurrentControlSet\\Services\\SharedAccess\\Parameters\\FirewallPolicy\\'
            $firewall = @(@('Domain', 'DomainProfile'), @('Private', 'StandardProfile'), @('Public', 'PublicProfile')) | ForEach-Object {
                [ordered]@{ name = $_[0]; enabled = (Get-ItemProperty ($policy + $_[1])).EnableFirewall } }
            $plan = Get-CimInstance -Namespace root/cimv2/power -ClassName Win32_PowerPlan -Filter 'IsActive=True'
            $r = [ordered]@{
              os = [ordered]@{
                caption = $os.Caption; version = $os.Version; build = $os.BuildNumber; displayVersion = $cv.DisplayVersion
                ubr = $cv.UBR; edition = $cv.EditionID; architecture = $os.OSArchitecture
                installed = (D $os.InstallDate); booted = (D $os.LastBootUpTime)
                registeredUser = $os.RegisteredUser; organization = $os.Organization; productId = $cv.ProductId
                locale = (Get-Culture).Name; uiLanguage = (Get-UICulture).Name; timeZone = (Get-TimeZone).DisplayName
                systemDrive = $os.SystemDrive; windowsDirectory = $os.WindowsDirectory
                memoryVisibleKb = $os.TotalVisibleMemorySize; memoryFreeKb = $os.FreePhysicalMemory
                virtualTotalKb = $os.TotalVirtualMemorySize; virtualFreeKb = $os.FreeVirtualMemory
              }
              computer = [ordered]@{
                name = $cs.Name; manufacturer = $cs.Manufacturer; model = $cs.Model; systemType = $cs.SystemType
                pcSystemType = $cs.PCSystemType; domain = $cs.Domain; partOfDomain = $cs.PartOfDomain
                workgroup = $cs.Workgroup; userName = $cs.UserName; totalMemory = $cs.TotalPhysicalMemory
                hypervisor = $cs.HypervisorPresent; memorySlots = $slots
                uuid = $product.UUID; productName = $product.Name; productVendor = $product.Vendor
                biosVendor = $bios.Manufacturer; biosVersion = $bios.SMBIOSBIOSVersion; biosDate = (D $bios.ReleaseDate)
                biosSerial = $bios.SerialNumber; smbios = "$($bios.SMBIOSMajorVersion).$($bios.SMBIOSMinorVersion)"
                boardMaker = $board.Manufacturer; boardProduct = $board.Product; boardVersion = $board.Version
                boardSerial = $board.SerialNumber; firmware = $env:firmware_type
              }
              processors = @(All Win32_Processor | ForEach-Object { [ordered]@{
                name = $_.Name; manufacturer = $_.Manufacturer; cores = $_.NumberOfCores; logical = $_.NumberOfLogicalProcessors
                maxMhz = $_.MaxClockSpeed; currentMhz = $_.CurrentClockSpeed; l2Kb = $_.L2CacheSize; l3Kb = $_.L3CacheSize
                socket = $_.SocketDesignation; virtualization = $_.VirtualizationFirmwareEnabled; description = $_.Description } })
              memory = @(All Win32_PhysicalMemory | ForEach-Object { [ordered]@{
                slot = $_.DeviceLocator; bank = $_.BankLabel; capacity = $_.Capacity; speed = $_.Speed
                configuredSpeed = $_.ConfiguredClockSpeed; manufacturer = $_.Manufacturer; partNumber = $_.PartNumber
                type = $_.SMBIOSMemoryType; formFactor = $_.FormFactor } })
              physicalDisks = @(Get-CimInstance -Namespace root/Microsoft/Windows/Storage -ClassName MSFT_PhysicalDisk |
                ForEach-Object { [ordered]@{
                name = $_.FriendlyName; media = $_.MediaType; bus = $_.BusType; size = $_.Size
                health = $_.HealthStatus; serial = $_.SerialNumber; firmware = $_.FirmwareVersion } })
              diskDrives = @(All Win32_DiskDrive | ForEach-Object { [ordered]@{
                name = $_.Model; size = $_.Size; bus = $_.InterfaceType; media = $_.MediaType
                partitions = $_.Partitions; serial = $_.SerialNumber; firmware = $_.FirmwareRevision } })
              volumes = @(All Win32_LogicalDisk | ForEach-Object { [ordered]@{
                drive = $_.DeviceID; label = $_.VolumeName; fileSystem = $_.FileSystem; size = $_.Size
                free = $_.FreeSpace; type = $_.DriveType } })
              video = @(All Win32_VideoController | ForEach-Object { [ordered]@{
                name = $_.Name; driverVersion = $_.DriverVersion; driverDate = (D $_.DriverDate)
                memory = $(if ($vram[[string]$_.Name]) { $vram[[string]$_.Name] } else { $_.AdapterRAM })
                width = $_.CurrentHorizontalResolution; height = $_.CurrentVerticalResolution
                refresh = $_.CurrentRefreshRate; processor = $_.VideoProcessor; status = $_.Status } })
              monitors = @(Get-CimInstance -Namespace root/wmi -ClassName WmiMonitorID | ForEach-Object { [ordered]@{
                name = (Text $_.UserFriendlyName); maker = (Text $_.ManufacturerName); year = $_.YearOfManufacture } })
              adapters = @(Get-CimInstance Win32_NetworkAdapter -Filter 'PhysicalAdapter=True' | ForEach-Object {
                $c = $configs[[string]$_.InterfaceIndex]
                [ordered]@{
                  name = $_.NetConnectionID; description = $_.Name; manufacturer = $_.Manufacturer; mac = $_.MACAddress
                  speed = $_.Speed; status = $_.NetConnectionStatus; enabled = $_.NetEnabled
                  addresses = @($c.IPAddress | Where-Object { $_ }); subnets = @($c.IPSubnet | Where-Object { $_ })
                  gateways = @($c.DefaultIPGateway | Where-Object { $_ }); dns = @($c.DNSServerSearchOrder | Where-Object { $_ })
                  dhcp = $c.DHCPEnabled; dhcpServer = $c.DHCPServer; dnsSuffix = $c.DNSDomain } })
              security = [ordered]@{
                antivirus = @(Get-CimInstance -Namespace root/SecurityCenter2 -ClassName AntiVirusProduct | ForEach-Object {
                  [ordered]@{ name = $_.displayName; state = $_.productState } })
                firewall = @($firewall)
                uac = $uac; secureBoot = $secureBoot
                realTimeProtection = $defender.RealTimeProtectionEnabled
                signaturesUpdated = (D $defender.AntivirusSignatureLastUpdated)
              }
              batteries = @(All Win32_Battery | ForEach-Object { [ordered]@{
                name = $_.Name; charge = $_.EstimatedChargeRemaining; status = $_.BatteryStatus
                minutesLeft = $_.EstimatedRunTime; chemistry = $_.Chemistry } })
              powerPlan = $plan.ElementName
            }
            $r | ConvertTo-Json -Depth 6 -Compress
            """;

    private CimScript() {
    }

    /** {@code powershell.exe} from System32 (never from PATH) with the encoded script. */
    static List<String> command() {
        String encoded = Base64.getEncoder().encodeToString(SCRIPT.getBytes(StandardCharsets.UTF_16LE));
        return List.of(CommandRunner.system32("WindowsPowerShell\\v1.0\\powershell.exe"),
                "-NoLogo", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded);
    }
}
