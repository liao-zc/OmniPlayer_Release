param([switch]$Convert)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path

function Convert-InlineMarkdown([string]$text) {
    $text = [System.Net.WebUtility]::HtmlEncode($text)
    $text = [regex]::Replace($text, '`([^`]+)`', '<code>$1</code>')
    $text = [regex]::Replace($text, '!\[([^\]]*)\]\(([^)]+)\)', '<img alt="$1" src="$2">')
    $text = [regex]::Replace($text, '\[([^\]]+)\]\(([^)]+)\)', '<a href="$2">$1</a>')
    $text = [regex]::Replace($text, '\*\*([^*]+)\*\*', '<strong>$1</strong>')
    $text = [regex]::Replace($text, '(?<!\*)\*([^*]+)\*(?!\*)', '<em>$1</em>')
    return $text
}

function Convert-MarkdownBody([string]$source) {
    $lines = $source -split "`r?`n"
    $out = [System.Collections.Generic.List[string]]::new()
    $paragraph = [System.Collections.Generic.List[string]]::new()
    $state = @{ ListType = ''; InTable = $false; TableFirstRow = $false }
    $inCode = $false
    $code = [System.Collections.Generic.List[string]]::new()
    $flushParagraph = { if ($paragraph.Count) { $out.Add('<p>' + (Convert-InlineMarkdown (($paragraph -join ' ').Trim())) + '</p>'); $paragraph.Clear() } }
    $closeList = { if ($state.ListType) { $out.Add("</$($state.ListType)>"); $state.ListType = '' } }
    $closeTable = { if ($state.InTable) { $out.Add('</tbody></table>'); $state.InTable = $false } }
    foreach ($line in $lines) {
        if ($line -match '^\s*```') {
            & $flushParagraph; & $closeList; & $closeTable
            if ($inCode) { $out.Add('<pre><code>' + [System.Net.WebUtility]::HtmlEncode(($code -join "`n")) + '</code></pre>'); $code.Clear(); $inCode = $false }
            else { $inCode = $true }
            continue
        }
        if ($inCode) { $code.Add($line); continue }
        if ([string]::IsNullOrWhiteSpace($line)) { & $flushParagraph; & $closeList; & $closeTable; continue }
        if ($line -match '^\|?\s*:?-{3,}') { continue }
        if ($line -match '^\s*\|.*\|\s*$') {
            & $flushParagraph; & $closeList
            $cells = @($line.Trim().Trim('|').Split('|') | ForEach-Object { $_.Trim() })
            if (-not $state.InTable) { $out.Add('<table><tbody>'); $state.InTable = $true; $state.TableFirstRow = $true }
            $tag = if ($state.TableFirstRow) { 'th' } else { 'td' }
            $out.Add('<tr>' + (($cells | ForEach-Object { '<' + $tag + '>' + (Convert-InlineMarkdown $_) + '</' + $tag + '>' }) -join '') + '</tr>')
            $state.TableFirstRow = $false
            continue
        }
        & $closeTable
        if ($line -match '^\s*(#{1,6})\s+(.+)$') {
            & $flushParagraph; & $closeList
            $level = $Matches[1].Length; $out.Add("<h$level>" + (Convert-InlineMarkdown $Matches[2]) + "</h$level>"); continue
        }
        if ($line -match '^\s*[-*+]\s+(.+)$') {
            & $flushParagraph
            if ($state.ListType -ne 'ul') { & $closeList; $out.Add('<ul>'); $state.ListType = 'ul' }
            $out.Add('<li>' + (Convert-InlineMarkdown $Matches[1]) + '</li>'); continue
        }
        if ($line -match '^\s*\d+[.)]\s+(.+)$') {
            & $flushParagraph
            if ($state.ListType -ne 'ol') { & $closeList; $out.Add('<ol>'); $state.ListType = 'ol' }
            $out.Add('<li>' + (Convert-InlineMarkdown $Matches[1]) + '</li>'); continue
        }
        if ($line -match '^\s*>\s?(.*)$') { & $flushParagraph; & $closeList; $out.Add('<blockquote><p>' + (Convert-InlineMarkdown $Matches[1]) + '</p></blockquote>'); continue }
        if ($line -match '^\s*---+\s*$') { & $flushParagraph; & $closeList; $out.Add('<hr>'); continue }
        $paragraph.Add($line.Trim())
    }
    & $flushParagraph; & $closeList; & $closeTable
    if ($inCode) { $out.Add('<pre><code>' + [System.Net.WebUtility]::HtmlEncode(($code -join "`n")) + '</code></pre>') }
    return $out -join "`n"
}

if ($Convert) {
    $sources = @(Get-ChildItem (Join-Path $root 'docs') -Filter '*.md' -File) + @(Get-Item (Join-Path $root 'THIRD_PARTY_NOTICES.md'))
    $sources | ForEach-Object {
        $source = [IO.File]::ReadAllText($_.FullName, [Text.Encoding]::UTF8)
        $body = Convert-MarkdownBody $source
        $html = @"
<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>$([System.Net.WebUtility]::HtmlEncode($_.BaseName)) - OmniPlayer</title>
<style>body{font:16px/1.65 system-ui,sans-serif;max-width:1100px;margin:2rem auto;padding:0 1.25rem;color:#222}h1,h2,h3{line-height:1.3}table{border-collapse:collapse;width:100%;margin:1rem 0;font-size:.92em}td,th{border:1px solid #ccd2d8;padding:.45rem;text-align:left;vertical-align:top}th{background:#eef2f5}code,pre{background:#f2f4f7}code{padding:.1rem .25rem}pre{padding:1rem;overflow:auto}img{max-width:100%;height:auto}a{color:#075d9c}blockquote{border-left:3px solid #9aa;padding-left:1rem;color:#555}</style>
</head><body>
$body
</body></html>
"@
        $target = [IO.Path]::ChangeExtension($_.FullName, '.html')
        [IO.File]::WriteAllText($target, $html, [Text.UTF8Encoding]::new($false))
        Remove-Item -LiteralPath $_.FullName
        Write-Host "Converted $($_.Name) -> $([IO.Path]::GetFileName($target))"
    }
}
