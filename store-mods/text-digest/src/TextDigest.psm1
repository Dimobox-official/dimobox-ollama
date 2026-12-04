function Initialize-DimoboxPlugin($Api) {
    $Api.Commands['sha256-text'] = [pscustomobject]@{
        Title='Text Digest'; Description='/sha256-text example'
        Handler={
            param([string]$Text)
            if([string]::IsNullOrEmpty($Text)){return 'Usage: /sha256-text example'}
            $sha=[System.Security.Cryptography.SHA256]::Create()
            try {
                $bytes=[System.Text.Encoding]::UTF8.GetBytes($Text)
                [System.BitConverter]::ToString($sha.ComputeHash($bytes)).Replace('-','').ToLowerInvariant()
            } finally { $sha.Dispose() }
        }
    }
}
Export-ModuleMember -Function Initialize-DimoboxPlugin
