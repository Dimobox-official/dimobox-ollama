function Initialize-DimoboxPlugin($Api) {
    $Api.Commands['json-check'] = [pscustomobject]@{
        Title='JSON Check'; Description='/json-check {"name":"demo"}'
        Handler={
            param([string]$Text)
            if([string]::IsNullOrWhiteSpace($Text)){return 'Usage: /json-check {"name":"demo"}'}
            if($Text.Length -gt 100000){return 'Maximum JSON input is 100,000 characters.'}
            try {
                $parsed=ConvertFrom-Json -InputObject ('{"value":'+$Text+'}') -ErrorAction Stop
                if(@($parsed.PSObject.Properties).Count -ne 1 -or !$parsed.PSObject.Properties['value']){throw 'Expected one JSON value.'}
                ConvertTo-Json -InputObject $parsed.value -Depth 40
            } catch {'JSON: '+$_.Exception.Message}
        }
    }
}
Export-ModuleMember -Function Initialize-DimoboxPlugin
