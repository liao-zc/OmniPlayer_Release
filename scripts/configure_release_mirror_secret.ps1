$ErrorActionPreference = 'Stop'
try { $PSNativeCommandUseErrorActionPreference = $false } catch {}

$releaseRepository = 'liao-zc/OmniPlayer_Release'
$sourceRepository = 'liao-zc/OmniPlayer'
& gh auth status *> $null
if ($LASTEXITCODE -ne 0) { throw 'Sign in with gh auth login first; this account must be able to update Actions secrets in the main repository.' }

$secureToken = Read-Host 'Fine-grained token for OmniPlayer_Release (Contents read/write). The token is not stored in this script.' -AsSecureString
if ($secureToken.Length -lt 20) { throw 'The token is too short.' }
$tokenPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureToken)
$plainToken = $null
$oldGhToken = $env:GH_TOKEN
try {
    $plainToken = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($tokenPointer)
    $env:GH_TOKEN = $plainToken
    $validatedRepository = (& gh api "repos/$releaseRepository" --jq '.full_name' 2>&1 | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $validatedRepository -ine $releaseRepository) {
        throw 'The token cannot access OmniPlayer_Release. Create a fine-grained token limited to that repository with Contents read/write.'
    }

    # Use gh's existing local login to set an encrypted Actions secret. Avoid
    # putting either token on a command line or writing it to a local file.
    Remove-Item Env:GH_TOKEN -ErrorAction SilentlyContinue
    $plainToken | & gh secret set OMNIPLAYER_RELEASE_TOKEN --repo $sourceRepository
    if ($LASTEXITCODE -ne 0) { throw 'Could not set the OMNIPLAYER_RELEASE_TOKEN Actions secret.' }
    Write-Host 'Configured Actions secret OMNIPLAYER_RELEASE_TOKEN. Existing FMP signing secrets were left unchanged.'
} finally {
    if ($null -ne $tokenPointer -and $tokenPointer -ne [IntPtr]::Zero) {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($tokenPointer)
    }
    $plainToken = $null
    $secureToken.Dispose()
    if ($null -ne $oldGhToken) { $env:GH_TOKEN = $oldGhToken }
    else { Remove-Item Env:GH_TOKEN -ErrorAction SilentlyContinue }
}
