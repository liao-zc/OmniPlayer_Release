"""Static acceptance for the native per-site network playback pipeline."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
read = lambda path: (ROOT / path).read_text(encoding="utf-8")
providers = read("network/src/main/java/com/omniplayer/network/NetworkSiteSearchAdapters.kt")
catalog = read("network/src/main/java/com/omniplayer/network/NetworkCatalog.kt")
tests = read("network/src/test/java/com/omniplayer/network/NetworkCatalogTest.kt")
player = read("network/src/main/java/com/omniplayer/network/NetworkPlayerActivity.kt")
workbook_source = read("scripts/build_requirements_workbook.ps1")
integration_doc = read("docs/network-provider-integration.html")

checks = {
    "provider adapter owns independent search, episode, and public media stages": all(
        token in providers for token in ("data class ProviderAdapter", "val search:", "val episodes:", "val publicMedia:")
    ),
    "all five configured providers are registered explicitly": all(
        f'"{site}" to ProviderAdapter' in providers for site in ("youku", "iqiyi", "tencent", "mango", "bilibili")
    ),
    "search, episode loading, and media resolution route through the provider registry": all(
        token in providers for token in ("providers[site.id.lowercase()]?.search", "providers[site.id.lowercase()]?.episodes", "providers[site.id.lowercase()]?.publicMedia")
    ),
    "custom websites continue to use generic HTML detail and media extraction": all(
        token in catalog for token in ("NetworkSiteAdapters.forSite(site.id)", "extractPublicMedia(site, document)", "parseDetail(site, video, document)")
    ),
    "VIP media resolution exits before invoking any provider resolver": "if (episode.vipRequired || NetworkCatalog.isVipRequired(episode.title + \" \" + episode.pageUrl)) return \"\"" in providers,
    "provider routing and VIP boundary have focused regression cases": all(
        name in tests for name in ("nativeProviderPipelineHasIndependentAdaptersForEachConfiguredPlatform", "providerPublicMediaStageNeverResolvesVipEpisodes")
    ),
    "episodes continue to play through the app's Media3 player": "NetworkPlayerActivity::class.java" in read("network/src/main/java/com/omniplayer/network/NetworkDetailActivity.kt") and "ExoPlayer.Builder" in player,
    "the new requirement and atomic CI case are recorded in the workbook source": "Add-RequirementRow 'N53'" in workbook_source and "Add-CiRow 'CI-160'" in workbook_source,
    "HTML documentation explains site rules, native Media3 playback, and access limits": all(token in integration_doc for token in ("\u7ad9\u70b9\u9002\u914d\u5668", "Media3", "DRM", "\u767b\u5f55")),
}

for name, passed in checks.items():
    print(("PASS" if passed else "FAIL") + "\t" + name)
if not all(checks.values()):
    raise SystemExit("Network provider architecture checks failed")
