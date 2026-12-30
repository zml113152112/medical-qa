$ErrorActionPreference = 'Continue'
$base = "http://localhost:8080/api/v1"
$tools = "C:\Users\zml\AppData\Local\Temp\mqa-pg"
$sample = "$tools\sample-knowledge.txt"
$sample2 = "$tools\sample-knowledge-v2.txt"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$script:pass = 0
$script:fail = 0

function Check($name, $cond, $detail) {
    if ($cond) { $script:pass++; Write-Output "PASS $name" }
    else { $script:fail++; Write-Output ("FAIL " + $name + " :: " + $detail) }
}

function Invoke-Api {
    param($Method, $Path, $Token, $Body)
    $headers = @{}
    if ($Token) { $headers["Authorization"] = "Bearer $Token" }
    if ($null -ne $Body) {
        $json = $Body | ConvertTo-Json -Compress -Depth 6
        $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
        $headers["Content-Type"] = "application/json; charset=utf-8"
        return Invoke-RestMethod -Method $Method -Uri ($base + $Path) -Headers $headers -Body $bytes -TimeoutSec 30
    }
    return Invoke-RestMethod -Method $Method -Uri ($base + $Path) -Headers $headers -TimeoutSec 30
}

# ---- 0. 等待应用启动 ----
$ready = $false
for ($i = 0; $i -lt 80; $i++) {
    try { $r = Invoke-RestMethod "$base/system/health" -TimeoutSec 2; if ($r.code -eq 200) { $ready = $true; break } }
    catch { Start-Sleep -Milliseconds 500 }
}
Check "app started" $ready "health not reachable"
if (-not $ready) { Write-Output "ABORT"; exit 1 }

# ---- 1. 认证与权限 ----
$noAuth = Invoke-RestMethod "$base/knowledge/document/page" -TimeoutSec 10
Check "01 no token -> 401" ($noAuth.code -eq 401) ("code=" + $noAuth.code)
$bad = Invoke-Api POST "/auth/login" $null @{ username = "admin"; password = "wrong" }
Check "02 wrong password -> 401" ($bad.code -eq 401) ("code=" + $bad.code)
$login = Invoke-Api POST "/auth/login" $null @{ username = "admin"; password = "CHANGE_ME_ADMIN_PASSWORD" }
$token = $login.data.token
Check "03 login -> token" ($login.code -eq 200 -and $token) ("code=" + $login.code)
$cur = Invoke-Api GET "/auth/current" $token
Check "04 current user ADMIN" ($cur.data.roleCode -eq "ADMIN") ("role=" + $cur.data.roleCode)
$page = Invoke-Api GET "/knowledge/document/page?pageNum=1&pageSize=5" $token
Check "05 document page" ($page.code -eq 200) ("code=" + $page.code)
$tree = Invoke-Api GET "/knowledge/category/tree" $token
Check "06 category tree" ($tree.code -eq 200 -and $tree.data.Count -ge 1) ("count=" + $tree.data.Count)
$pubCat = Invoke-RestMethod "$base/knowledge/public/categories"
Check "07 public categories (no auth)" ($pubCat.code -eq 200) ("code=" + $pubCat.code)

# ---- 2. 分类 / 标签 CRUD ----
$cat = Invoke-Api POST "/knowledge/category" $token @{ parentId = "0"; categoryCode = "API_TEST_CAT"; categoryName = "API Test Category"; categoryType = "DISEASE"; sortOrder = 99 }
$catId = $cat.data.id
Check "08 category create" ($cat.code -eq 200 -and $catId) ("resp=" + ($cat | ConvertTo-Json -Compress))
$catSt = Invoke-Api PUT "/knowledge/category/$catId/status" $token @{ status = "DISABLED" }
Check "09 category status" ($catSt.code -eq 200) ("code=" + $catSt.code)
$catUp = Invoke-Api PUT "/knowledge/category/$catId" $token @{ parentId = "0"; categoryCode = "API_TEST_CAT"; categoryName = "API Test Category Updated"; categoryType = "DISEASE"; sortOrder = 98 }
Check "10 category update" ($catUp.code -eq 200) ("code=" + $catUp.code)
$tag = Invoke-Api POST "/knowledge/tag" $token @{ tagName = "API Test Tag"; tagCode = "API_TEST_TAG" }
$tagId = $tag.data.id
Check "11 tag create" ($tag.code -eq 200 -and $tagId) ("code=" + $tag.code)
$tagList = Invoke-Api GET "/knowledge/tag?keyword=API" $token
Check "12 tag list" ($tagList.code -eq 200 -and $tagList.data.records.Count -ge 1) ("code=" + $tagList.code)
$tagUp = Invoke-Api PUT "/knowledge/tag/$tagId" $token @{ tagName = "API Test Tag Updated"; tagCode = "API_TEST_TAG" }
Check "13 tag update" ($tagUp.code -eq 200) ("code=" + $tagUp.code)

# ---- 3. 上传 -> 解析 -> 切片 ----
$sb = New-Object System.Text.StringBuilder
[void]$sb.AppendLine("1.1 Overview of Hypertension")
for ($i = 1; $i -le 14; $i++) {
    [void]$sb.AppendLine(("Blood pressure measurement and lifestyle management are essential for adults. " * 12) + "Section paragraph " + $i + ".")
}
[void]$sb.AppendLine("2.1 Clinical Manifestations")
for ($i = 1; $i -le 14; $i++) {
    [void]$sb.AppendLine(("Common symptoms include headache dizziness and elevated systolic readings. " * 12) + "Clinical paragraph " + $i + ".")
}
[System.IO.File]::WriteAllText($sample, $sb.ToString(), (New-Object System.Text.UTF8Encoding($false)))
[void]$sb.AppendLine("3.1 Prevention and Follow-up")
for ($i = 1; $i -le 8; $i++) {
    [void]$sb.AppendLine(("Regular follow-up and home blood pressure monitoring improve long term outcomes. " * 12) + "Prevention paragraph " + $i + ".")
}
[System.IO.File]::WriteAllText($sample2, $sb.ToString(), (New-Object System.Text.UTF8Encoding($false)))
$uploadJson = & curl.exe -s -X POST "$base/knowledge/document/upload" -H "Authorization: Bearer $token" -F "file=@$sample" -F "title=Hypertension Guide" -F "categoryId=101" -F "publisher=Test Publisher" -F "effectiveDate=2026-01-01" -F "expireDate=2028-12-31"
$upload = $uploadJson | ConvertFrom-Json
$docId = $upload.data.documentId
$taskId = $upload.data.parseTaskId
Check "14 upload" ($upload.code -eq 200 -and $docId -and $taskId) ("resp=" + $uploadJson)
if (-not $docId) { Write-Output "ABORT: no documentId"; Write-Output "SUMMARY pass=$script:pass fail=$script:fail"; exit 1 }

$task = $null
for ($i = 0; $i -lt 40; $i++) {
    $task = Invoke-Api GET "/knowledge/parse/task/$taskId" $token
    if ($task.data.status -eq "PARSED" -or $task.data.status -eq "FAILED") { break }
    Start-Sleep -Milliseconds 500
}
Check "15 parse task -> PARSED" ($task.code -eq 200 -and $task.data.status -eq "PARSED") ("status=" + $task.data.status + " err=" + $task.data.errorMessage)
Check "16 parse task stage DONE" ($task.data.stage -eq "DONE" -and $task.data.progress -eq 100) ("stage=" + $task.data.stage)
$tasks = Invoke-Api GET "/knowledge/parse/tasks?pageNum=1&pageSize=5" $token
Check "17 parse tasks list" ($tasks.code -eq 200 -and $tasks.data.total -ge 1) ("code=" + $tasks.code)
$detail = Invoke-Api GET "/knowledge/document/$docId" $token
Check "18 document detail" ($detail.code -eq 200 -and $detail.data.contentPreview) ("code=" + $detail.code)
$versions = Invoke-Api GET "/knowledge/document/$docId/versions" $token
Check "19 versions" ($versions.code -eq 200 -and $versions.data.Count -ge 1) ("code=" + $versions.code)
$chunks = Invoke-Api GET "/knowledge/document/$docId/chunks?pageSize=50" $token
Check "20 chunks generated" ($chunks.code -eq 200 -and $chunks.data.total -ge 2) ("total=" + $chunks.data.total)
$c0 = $chunks.data.records[0]
Check "21 chunk metadata" ($c0.sectionPath -and $c0.contextMeta -and $c0.contentHash -and $c0.embeddingStatus -eq "NOT_INDEXED") ("section=" + $c0.sectionPath + " meta=" + ($c0.contextMeta | ConvertTo-Json -Compress))

# ---- 4. 审核 -> 发布 -> C 端 ----
$early = Invoke-Api POST "/knowledge/document/$docId/publish" $token @{}
Check "22 publish before review -> 3006" ($early.code -eq 3006) ("code=" + $early.code)
$todo = Invoke-Api GET "/knowledge/review/todo?pageSize=20" $token
Check "23 review todo" ($todo.code -eq 200 -and ($todo.data.records | Where-Object { $_.id -eq $docId })) ("total=" + $todo.data.total)
$rev = Invoke-Api POST "/knowledge/document/$docId/review" $token @{ result = "APPROVED"; opinion = "Content matches source" }
Check "24 review APPROVED" ($rev.code -eq 200 -and $rev.data.result -eq "APPROVED") ("code=" + $rev.code)
$revs = Invoke-Api GET "/knowledge/document/$docId/reviews" $token
Check "25 review records" ($revs.code -eq 200 -and $revs.data.Count -ge 1) ("code=" + $revs.code)
$pub = Invoke-Api POST "/knowledge/document/$docId/publish" $token @{}
Check "26 publish" ($pub.code -eq 200 -and $pub.data.eligibleChunkCount -ge 1) ("code=" + $pub.code + " eligible=" + $pub.data.eligibleChunkCount)
$pd = Invoke-RestMethod "$base/knowledge/public/document/$docId"
Check "27 public document (no auth)" ($pd.code -eq 200 -and $pd.data.chunks.Count -ge 1 -and $pd.data.disclaimer) ("code=" + $pd.code)
$ps = Invoke-RestMethod "$base/knowledge/public/search?keyword=blood%20pressure"
Check "28 public search" ($ps.code -eq 200 -and $ps.data.total -ge 1) ("code=" + $ps.code + " total=" + $ps.data.total)
$dash = Invoke-Api GET "/knowledge/dashboard/overview" $token
Check "29 dashboard overview" ($dash.code -eq 200 -and $dash.data.documentTotal -ge 1) ("code=" + $dash.code)
$audit = Invoke-Api GET "/knowledge/audit-log/page?pageSize=5" $token
Check "30 audit log page" ($audit.code -eq 200 -and $audit.data.total -ge 1) ("code=" + $audit.code)

# ---- 5. 状态机约束、下线、切片操作、版本 ----
$rbPub = Invoke-Api POST "/knowledge/document/$docId/chunk/rebuild" $token @{}
Check "31 rebuild on PUBLISHED -> 3007" ($rbPub.code -eq 3007) ("code=" + $rbPub.code)
$off = Invoke-Api POST "/knowledge/document/$docId/offline" $token @{ reason = "API verification" }
Check "32 offline" ($off.code -eq 200) ("code=" + $off.code)
$pdOff = Invoke-RestMethod "$base/knowledge/public/document/$docId"
Check "33 public document after offline -> 3003" ($pdOff.code -eq 3003) ("code=" + $pdOff.code)
$rbBad = Invoke-Api POST "/knowledge/document/$docId/chunk/rebuild" $token @{ minTokens = 100; maxTokens = 900; overlapTokens = 10 }
Check "34 rebuild invalid params -> 3009" ($rbBad.code -eq 3009) ("code=" + $rbBad.code)
$rb = Invoke-Api POST "/knowledge/document/$docId/chunk/rebuild" $token @{}
Check "35 rebuild chunks" ($rb.code -eq 200 -and $rb.data.chunkCount -ge 1) ("resp=" + ($rb | ConvertTo-Json -Compress))
$chunks2 = Invoke-Api GET "/knowledge/document/$docId/chunks?pageSize=50" $token
$chunkId = $chunks2.data.records[0].id
$cu = Invoke-Api PUT "/knowledge/chunk/$chunkId" $token @{ title = "Updated title"; content = "Updated content for verification of hash recompute." }
Check "36 chunk update" ($cu.code -eq 200 -and $cu.data.embeddingStatus -eq "NOT_INDEXED") ("code=" + $cu.code)
$cs = Invoke-Api PUT "/knowledge/chunk/$chunkId/status" $token @{ status = "DISABLED" }
Check "37 chunk status" ($cs.code -eq 200) ("code=" + $cs.code)
$setTags = Invoke-Api PUT "/knowledge/document/$docId/tags" $token @{ tagIds = @($tagId) }
Check "38 set document tags" ($setTags.code -eq 200) ("code=" + $setTags.code)
$tagDelUsed = Invoke-Api DELETE "/knowledge/tag/$tagId" $token
Check "39 delete used tag -> 3014" ($tagDelUsed.code -eq 3014) ("code=" + $tagDelUsed.code)
$clearTags = Invoke-Api PUT "/knowledge/document/$docId/tags" $token @{ tagIds = @() }
Check "40 clear tags" ($clearTags.code -eq 200) ("code=" + $clearTags.code)
$tagDel = Invoke-Api DELETE "/knowledge/tag/$tagId" $token
Check "41 delete tag" ($tagDel.code -eq 200) ("code=" + $tagDel.code)
$upd = Invoke-Api PUT "/knowledge/document/$docId" $token @{ title = "Hypertension Guide Updated"; changeNote = "API verification" }
Check "42 document update (new version)" ($upd.code -eq 200 -and $upd.data.version -eq "v1.1") ("code=" + $upd.code + " version=" + $upd.data.version)
$rbk = Invoke-Api POST "/knowledge/document/$docId/version/v1.0/rollback" $token @{ changeNote = "rollback test" }
Check "43 version rollback" ($rbk.code -eq 200 -and $rbk.data.versionNo -ne "v1.0") ("code=" + $rbk.code)
$repJson = & curl.exe -s -X POST "$base/knowledge/document/$docId/file" -H "Authorization: Bearer $token" -F "file=@$sample2" -F "changeNote=replace test"
$rep = $repJson | ConvertFrom-Json
Check "44 replace file" ($rep.code -eq 200 -and $rep.data.parseTaskId) ("resp=" + $repJson)
$catDel = Invoke-Api DELETE "/knowledge/category/$catId" $token
Check "45 delete category" ($catDel.code -eq 200) ("code=" + $catDel.code)

# ---- 6. 删除与退出 ----
$del = Invoke-Api DELETE "/knowledge/document/$docId" $token
Check "46 document delete" ($del.code -eq 200) ("code=" + $del.code)
$gone = Invoke-Api GET "/knowledge/document/$docId" $token
Check "47 deleted document -> 3003" ($gone.code -eq 3003) ("code=" + $gone.code)
$logout = Invoke-Api POST "/auth/logout" $token
Check "48 logout" ($logout.code -eq 200) ("code=" + $logout.code)
$afterLogout = Invoke-RestMethod "$base/knowledge/document/page" -Headers @{ Authorization = "Bearer $token" }
Check "49 token invalid after logout -> 401" ($afterLogout.code -eq 401) ("code=" + $afterLogout.code)

Write-Output "SUMMARY pass=$script:pass fail=$script:fail"
if ($script:fail -gt 0) { exit 1 }
