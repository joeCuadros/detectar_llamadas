param(
    [string]$Destination,
    [ValidateSet('tiny','base')][string]$Model = 'tiny'
)
$ErrorActionPreference = 'Stop'
$expectedSha1 = if ($Model -eq 'base') { '465707469ff3a37a2b9b8d8f89f2f99de7299dac' } else { 'bd577a113a864445d4c299885e0cb97d4ba92b5f' }
if (-not $Destination) { $Destination = Join-Path $PSScriptRoot "../aplicativo/build/models/ggml-$Model.bin" }
$url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-$Model.bin"
$target = [IO.Path]::GetFullPath($Destination)
New-Item -ItemType Directory -Force ([IO.Path]::GetDirectoryName($target)) | Out-Null
if (Test-Path -LiteralPath $target) {
    if ((Get-FileHash -LiteralPath $target -Algorithm SHA1).Hash.ToLowerInvariant() -eq $expectedSha1) {
        Write-Output "Verified existing multilingual $Model model: $target"
        exit 0
    }
    throw "Existing model checksum differs; refusing to overwrite: $target"
}
$partial = "$target.download"
# No caller audio is sent; only the public model is downloaded. HTTPS plus upstream SHA1
# guards accidental/tampered payload changes; this hash is the upstream model identity.
Invoke-WebRequest -Uri $url -OutFile $partial
if ((Get-FileHash -LiteralPath $partial -Algorithm SHA1).Hash.ToLowerInvariant() -ne $expectedSha1) {
    throw "Whisper model checksum mismatch. Untrusted download kept at $partial; not installed."
}
Move-Item -LiteralPath $partial -Destination $target
Write-Output "Downloaded and verified multilingual $Model model: $target"
