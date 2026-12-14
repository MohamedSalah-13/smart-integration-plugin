param(
    [ValidateSet('openai', 'google_gemini', 'anthropic', 'groq')]
    [string]$Provider = 'openai',
    [string]$Model,
    [ValidateRange(1, 65535)]
    [int]$Port = 8083
)

$ErrorActionPreference = 'Stop'
$keyName = @{
    openai = 'OPENAI_API_KEY'
    google_gemini = 'GEMINI_API_KEY'
    anthropic = 'ANTHROPIC_API_KEY'
    groq = 'GROQ_API_KEY'
}[$Provider]

$oldKey = $env:SMART_INTEGRATION_AI_API_KEY
try {
    $key = [Environment]::GetEnvironmentVariable($keyName)
    if ([string]::IsNullOrWhiteSpace($key)) {
        $secret = Read-Host "Enter your $keyName (hidden)" -AsSecureString
        $key = [System.Net.NetworkCredential]::new('', $secret).Password
    }
    if ([string]::IsNullOrWhiteSpace($key)) { throw "A provider API key is required." }
    $env:SMART_INTEGRATION_AI_API_KEY = $key
    $options = "--server.port=$Port --smart-integration.ai.provider=$Provider"
    if ($Model) {
        if ($Model -match '\s') { throw "Model IDs cannot contain whitespace." }
        $options += " --smart-integration.ai.model=$Model"
    }
    & mvn -f (Join-Path $PSScriptRoot 'pom.xml') spring-boot:run "-Dspring-boot.run.arguments=$options"
    $result = $LASTEXITCODE
} finally {
    $env:SMART_INTEGRATION_AI_API_KEY = $oldKey
}
exit $result
