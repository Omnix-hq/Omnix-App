$ErrorActionPreference = 'Stop'

$signing = @($env:WINDOWS_CERTIFICATE, $env:WINDOWS_CERTIFICATE_PASSWORD,
             $env:WINDOWS_CERTIFICATE_THUMBPRINT, $env:WINDOWS_TIMESTAMP_URL)
$configured = @($signing | Where-Object { $_ }).Count
$config = @{}
if ($configured) {
  $validThumbprint = $env:WINDOWS_CERTIFICATE_THUMBPRINT -match '^[0-9a-fA-F]{40}$'
  $validTimestampUrl = $env:WINDOWS_TIMESTAMP_URL -match '^https://'
  if ($configured -ne $signing.Count -or !$validThumbprint -or !$validTimestampUrl) {
    throw 'Incomplete Windows signing setup.'
  }
  $pfx = Join-Path $env:RUNNER_TEMP 'windows-signing.pfx'
  try {
    [IO.File]::WriteAllBytes($pfx, [Convert]::FromBase64String($env:WINDOWS_CERTIFICATE))
    $password = ConvertTo-SecureString $env:WINDOWS_CERTIFICATE_PASSWORD -AsPlainText -Force
    $cert = Import-PfxCertificate -FilePath $pfx -CertStoreLocation Cert:\CurrentUser\My -Password $password
    if (!($cert | Where-Object { $_.HasPrivateKey -and $_.Thumbprint -eq $env:WINDOWS_CERTIFICATE_THUMBPRINT })) {
      throw 'Configured identity does not match the existing Windows certificate.'
    }
  } finally { if (Test-Path $pfx) { Remove-Item -LiteralPath $pfx } }
  $config = @{bundle = @{windows = @{certificateThumbprint = $env:WINDOWS_CERTIFICATE_THUMBPRINT
      digestAlgorithm = 'sha256'; timestampUrl = $env:WINDOWS_TIMESTAMP_URL; tsp = $true}}}
  "thumbprint=$($env:WINDOWS_CERTIFICATE_THUMBPRINT)" >> $env:GITHUB_OUTPUT
} else {
  'Windows package: unsigned preview.' >> $env:GITHUB_STEP_SUMMARY
}
$config | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $env:RUNNER_TEMP 'omnix-windows.json')
