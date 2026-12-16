package com.omniplayer.network

import com.omniplayer.network.model.*
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkCatalogTest {
    @Test fun iqiyiHomeRecommendationsUseOfficialDiscoverySearchAndAlbumParser() {
        assertTrue(NetworkSearchStrategy_Iqiyi.searchApiUrl("热播").contains("key=%E7%83%AD%E6%92%AD"))

        val payload = JSONObject().put("data", JSONObject().put("intentAlbum", JSONArray()
            .put(JSONObject().put("siteId", "iqiyi").put("title", "推荐剧集")
                .put("qipuId", "album-42").put("playQipuId", "episode-42")
                .put("img", "https://img.example/poster.jpg").put("promptDesc", "官方推荐"))
            .put(JSONObject().put("siteId", "other").put("title", "外站内容")
                .put("qipuId", "album-99").put("playQipuId", "episode-99"))))

        val result = NetworkSearchStrategy_Iqiyi.parseIqiyiRecommendations(payload).single()
        assertEquals("推荐剧集", result.title)
        assertEquals("https://www.iqiyi.com/a_album-42.html", result.url)
        assertEquals("iqiyi", result.siteId)
    }

    @Test fun searchCardsForOneOfficialCollectionMergeWithoutCombiningOtherSeasons() {
        fun card(id: String, title: String, episode: Int) = NetworkVideo(
            id = "tencent:$id-$episode", title = title,
            url = "https://v.qq.com/x/cover/$id/ep$episode.html", siteId = "tencent",
            episodeCount = 40, episodeCollectionId = id,
            episodes = listOf(NetworkEpisode("ep$episode", "第${episode}期", "https://v.qq.com/x/cover/$id/ep$episode.html"))
        )
        val firstSeason = card("good-voice-s1", "中国好声音 第1期", 1)
        val anotherSeason = card("good-voice-s2", "中国好声音 第二季", 2)

        val merged = NetworkSiteSearchAdapters.mergeSearchSeriesResults(
            listOf(firstSeason, card("good-voice-s1", "中国好声音 第40期", 40), anotherSeason)
        )

        assertEquals(2, merged.size)
        assertEquals(listOf(1, 40), merged.first().episodes.mapNotNull { NetworkSiteSearchAdapters.episodeNumber(it.title) })
        assertEquals("good-voice-s2", merged.last().episodeCollectionId)
    }

    @Test fun searchPreviewRowsDoNotBecomeAnInventedSeasonTotal() {
        val merged = NetworkSiteSearchAdapters.mergeSearchSeriesResults(listOf(
            NetworkVideo(
                id = "first", title = "Series episode 1", url = "https://v.qq.com/x/cover/season/1.html",
                siteId = "tencent", episodeCollectionId = "season",
                episodes = listOf(NetworkEpisode("ep1", "第1期", "https://v.qq.com/x/cover/season/1.html"))
            ),
            NetworkVideo(
                id = "second", title = "Series episode 2", url = "https://v.qq.com/x/cover/season/2.html",
                siteId = "tencent", episodeCollectionId = "season",
                episodes = listOf(NetworkEpisode("ep2", "第2期", "https://v.qq.com/x/cover/season/2.html"))
            )
        ))

        assertEquals(1, merged.size)
        assertEquals(0, merged.single().episodeCount)
        assertEquals(2, merged.single().episodes.size)
    }

    @Test fun bilibiliPreviewLengthDoesNotBecomeSeasonTotalWhenProviderOmitsCount() {
        val payload = JSONObject().put("code", 0).put("data", JSONObject().put("result", org.json.JSONArray().put(
            JSONObject().put("title", "Series").put("season_id", 42).put("link", "https://www.bilibili.com/bangumi/play/ss42")
                .put("eps", org.json.JSONArray().put(JSONObject().put("ep_id", 1).put("index_title", "第1集")))
        )))

        val video = NetworkSiteSearchAdapters.parseBilibiliMediaSearch(payload).single()

        assertEquals(1, video.episodes.size)
        assertEquals(0, video.episodeCount)
    }

    @Test fun tencentSupplementaryClipCardsStayOutsideOfficialSeasonResult() {
        fun item(videoId: String, episodeNo: Int) = JSONObject().put("videoInfo", JSONObject()
            .put("id", videoId).put("title", "中国好声音 第${episodeNo}期精彩片段")
            .put("subjectDoc", JSONObject().put("id", "voice-season-1").put("title", "中国好声音 第一季").put("videoNum", 13))
            .put("episodeSites", org.json.JSONArray().put(JSONObject().put("episodeInfoList", org.json.JSONArray().put(
                JSONObject().put("id", "ep-$episodeNo").put("title", "第${episodeNo}期")
                    .put("url", "https://v.qq.com/x/cover/voice-season-1/ep$episodeNo.html")
            )))))
        val payload = JSONObject().put("data", JSONObject().put("normalList", JSONObject().put(
            "itemList", org.json.JSONArray().put(item("clip-1", 1)).put(item("clip-2", 2))
        )))

        val parsed = NetworkSiteSearchAdapters.parseTencent(payload)
        val grouped = NetworkSiteSearchAdapters.mergeSearchSeriesResults(parsed)

        assertEquals(2, parsed.size)
        assertEquals(2, grouped.size)
        assertTrue(grouped.all { it.isSupplementary })
        assertTrue(grouped.all { it.episodeCollectionId.isBlank() })
        assertTrue(grouped.all { it.episodes.isEmpty() })
        assertTrue(grouped.all { it.title.contains("精彩片段") })
    }

    @Test fun tencentOfficialSeasonCardReplacesItsClipFeed() {
        fun clip(id: String, title: String, seconds: Int) = JSONObject().put("videoInfo", JSONObject()
            .put("id", id).put("title", title)
            .put("videoDoc", JSONObject().put("timeLong", seconds)))
        val official = JSONObject().put("videoInfo", JSONObject()
            .put("id", "voice-season-1-first").put("title", "中国好声音 第1期")
            .put("subjectDoc", JSONObject().put("id", "voice-season-1").put("title", "中国好声音").put("videoNum", 13))
            .put("episodeSites", JSONArray().put(JSONObject().put("episodeInfoList", JSONArray().put(
                JSONObject().put("id", "ep-1").put("title", "第1期")
                    .put("url", "https://v.qq.com/x/cover/voice-season-1/ep1.html")
            )))))
        val payload = JSONObject().put("data", JSONObject()
            .put("areaBoxList", JSONArray().put(JSONObject().put("itemList", JSONArray().put(official))))
            .put("normalList", JSONObject().put("itemList", JSONArray()
                .put(clip("clip-song", "中国好声音 纯享：那英战队合唱", 240))
                .put(clip("clip-talk", "中国好声音 那英战队四人合唱", 90)))))

        val parsed = NetworkSiteSearchAdapters.parseTencent(payload)
        val grouped = NetworkSiteSearchAdapters.mergeSearchSeriesResults(parsed)

        assertEquals(3, parsed.size)
        assertTrue(parsed.first().isOfficialCollection)
        assertEquals(1, grouped.size)
        assertTrue(grouped.single().isOfficialCollection)
        assertEquals("中国好声音", grouped.single().title)
    }

    @Test fun iqiyiAlbumCardSuppressesSingleVideoSearchClips() {
        fun doc(title: String, link: String, total: Int, seconds: Int) = JSONObject().put("albumDocInfo", JSONObject()
            .put("albumId", "album-voice").put("albumTitle", title).put("albumLink", link)
            .put("itemTotalNumber", total)
            .put("videoinfos", JSONArray().put(JSONObject().put("timeLength", seconds))))
        val payload = JSONObject().put("data", JSONObject().put("docinfos", JSONArray()
            .put(doc("中国好声音", "https://www.iqiyi.com/a_voice.html", 13, 5400))
            .put(doc("中国好声音 那英战队四人合唱", "https://www.iqiyi.com/v_clip.html", 0, 240))))

        val parsed = NetworkSiteSearchAdapters.parseIqiyi(payload)
        val grouped = NetworkSiteSearchAdapters.mergeSearchSeriesResults(parsed)

        assertEquals(2, parsed.size)
        assertTrue(parsed.first().isOfficialCollection)
        assertEquals(1, grouped.size)
        assertTrue(grouped.single().isOfficialCollection)
        assertEquals("中国好声音", grouped.single().title)
    }

    @Test fun providerDurationStringsBecomeSeconds() {
        assertEquals(90L, NetworkSearchResultPolicy.parseDurationSeconds("01:30"))
        assertEquals(3723L, NetworkSearchResultPolicy.parseDurationSeconds("1:02:03"))
        assertEquals(480L, NetworkSearchResultPolicy.parseDurationSeconds(480))
        assertEquals(0L, NetworkSearchResultPolicy.parseDurationSeconds(""))
    }

    @Test fun youkuFederatedSearchRoutesTencentSeriesThroughTencentAdapter() {
        val card = JSONObject().put("commonData", JSONObject()
            .put("showId", "youku-show")
            .put("realShowId", "youku-show")
            .put("isYouku", 0)
            .put("episodeTotal", 10)
            .put("titleDTO", JSONObject().put("displayName", "现在就出发 第四季"))
            .put("leftButtonDTO", JSONObject().put("action", JSONObject()
                .put("value", "https://v.qq.com/x/cover/mzc002001bk7moh/b4102vfzih2.html"))))
        val payload = JSONObject().put("pageComponentList", org.json.JSONArray().put(card))

        val result = NetworkSearchStrategy_Youku.parseYouku(payload).single()
        val selectedForYoukuSearch = NetworkSiteSearchAdapters.selectProviderSearchResults("youku", listOf(result)).single()

        assertEquals("tencent", selectedForYoukuSearch.siteId)
        assertEquals("youku", selectedForYoukuSearch.searchSiteId)
        assertEquals("mzc002001bk7moh", selectedForYoukuSearch.episodeCollectionId)
        assertEquals(10, selectedForYoukuSearch.episodeCount)
        assertTrue(NetworkCatalog.isOfficialSitePage(NetworkSites.defaults.first { it.id == "tencent" }, selectedForYoukuSearch.url))
        assertEquals("tencent", NetworkCatalog.officialSiteForUrl(selectedForYoukuSearch.url)?.id)
    }

    @Test fun tencentObjectEpisodeSitesRetainAllFortyFiveSeasonEpisodes() {
        val episodes = org.json.JSONArray().apply {
            for (number in 1..45) put(JSONObject()
                .put("id", "ep-$number")
                .put("title", number.toString())
                .put("url", "https://v.qq.com/x/cover/season-3/ep-$number.html"))
        }
        val info = JSONObject()
            .put("id", "season-3")
            .put("title", "少年包青天3")
            .put("subjectDoc", JSONObject().put("videoNum", 45))
            .put("episodeSites", JSONObject().put("uiType", 1).put("totalEpisode", 45)
                .put("episodeInfoList", episodes))
        val payload = JSONObject().put("data", JSONObject().put("normalList", JSONObject().put(
            "itemList", org.json.JSONArray().put(JSONObject().put("videoInfo", info))
        )))

        val video = NetworkSiteSearchAdapters.parseTencent(payload).single()

        assertEquals("season-3", video.episodeCollectionId)
        assertEquals(45, video.episodeCount)
        assertEquals(45, video.episodes.size)
        assertEquals("45", video.episodes.last().title)
    }

    @Test fun youkuSparsePreviewDoesNotPassCompletenessCheck() {
        val sparse = listOf(1, 2, 38, 39, 40).map { number ->
            NetworkEpisode("youku:$number", "少年包青天 第${number}集", "https://v.youku.com/v_show/id_X$number.html")
        }

        assertFalse(NetworkSearchStrategy_Youku.isCompleteYoukuEpisodeList(sparse, 5))
        assertFalse(NetworkSearchStrategy_Youku.isCompleteYoukuEpisodeList(sparse, 0))
        assertTrue(NetworkSearchStrategy_Youku.isCompleteYoukuEpisodeList(
            (1..5).map { number -> NetworkEpisode("youku:$number", "第${number}集", "https://v.youku.com/v_show/id_X$number.html") },
            5
        ))
    }

    @Test fun newerSearchRequestInvalidatesOlderPageResponse() {
        val tracker = NetworkSearchRequestTracker()
        val firstPageRequest = tracker.begin()
        val nextPageRequest = tracker.begin()

        assertFalse(tracker.isCurrent(firstPageRequest))
        assertTrue(tracker.isCurrent(nextPageRequest))
    }

    @Test fun allNetworkVideoSiteIsTheFirstDefaultEntry() {
        assertEquals("wsyzy", NetworkSites.defaults.first().id)
        assertEquals("全网视频", NetworkSites.defaults.first().name)
    }

    @Test fun youkuSearchRequestCarriesTheRequestedPage() {
        assertEquals(
            "https://search.youku.com/api/search?keyword=%E5%B0%91%E5%B9%B4%E5%8C%85%E9%9D%92%E5%A4%A9&pg=1&pageNo=1",
            NetworkSiteSearchAdapters.youkuSearchApiUrl("少年包青天")
        )
        assertTrue(NetworkSiteSearchAdapters.youkuSearchApiUrl("少年包青天", 2).endsWith("&pg=2&pageNo=2"))
    }

    @Test fun eachNativeSearchAdapterUsesRequestedProviderPageIndex() {
        assertTrue(NetworkSiteSearchAdapters.iqiyiSearchApiUrl("我是歌手", 2).endsWith("page=2&pageNo=2"))
        assertTrue(NetworkSiteSearchAdapters.bilibiliMediaSearchApiUrl("中国好声音", 2).contains("page=2&keyword="))
        assertTrue(NetworkSiteSearchAdapters.bilibiliVideoSearchApiUrl("中国好声音", 2).endsWith("&page=2"))
        assertEquals(1, NetworkSiteSearchAdapters.tencentSearchApiBody("我是歌手", 2).optInt("pagenum"))
        assertTrue(NetworkSiteSearchAdapters.mangoSearchApiUrl("少年包青天", 2).contains("&pn=2&"))
    }

    @Test fun tencentHomepageRecommendationsUseTheEmptyQuerySearchFeed() {
        val body = NetworkSearchStrategy_Tencent.searchBody("", 2)

        assertEquals("", body.optString("query"))
        assertEquals(1, body.optInt("pagenum"))
        assertTrue(body.optJSONArray("featureList")?.toString()?.contains("RECOMMEND_AI_QUERY") == true)
    }

    @Test fun htmlSearchPaginationUsesTheProvidersActualNextLink() {
        val document = Jsoup.parse(
            "<a class='next' href='/search?q=fixture&page=2'>下一页</a>",
            "https://provider.example/search?q=fixture&page=1"
        )

        assertEquals(
            "https://provider.example/search?q=fixture&page=2",
            NetworkCatalog.nextPageUrl(document)
        )
        assertEquals("", NetworkCatalog.nextPageUrl(Jsoup.parse("<span>最后一页</span>")))
    }

    @Test fun nativeSearchPaginationUsesProviderMetadataAndPageSize() {
        val paged = JSONObject("""{"data":{"page":{"totalPage":"3"}}}""")
        val final = JSONObject("""{"data":{"hasMore":false,"pageTotal":4}}""")
        val explicitNext = JSONObject("""{"data":{"hasNextPage":true}}""")
        val nestedCardFlag = JSONObject("""{"data":{"items":[{"hasMore":false}]}}""")

        assertTrue(NetworkSiteSearchAdapters.hasNextSearchPage(paged, page = 2, resultCount = 2, pageSize = 20))
        assertFalse(NetworkSiteSearchAdapters.hasNextSearchPage(paged, page = 3, resultCount = 20, pageSize = 20))
        assertFalse(NetworkSiteSearchAdapters.hasNextSearchPage(final, page = 1, resultCount = 10, pageSize = 10))
        assertTrue(NetworkSiteSearchAdapters.hasNextSearchPage(explicitNext, page = 1, resultCount = 1, pageSize = 20))
        assertTrue(NetworkSiteSearchAdapters.hasNextSearchPage(nestedCardFlag, page = 1, resultCount = 20, pageSize = 20))
        assertFalse(NetworkSiteSearchAdapters.hasNextSearchPage(JSONObject(), page = 1, resultCount = 9, pageSize = 10))
        assertTrue(NetworkSiteSearchAdapters.hasNextSearchPage(JSONObject(), page = 1, resultCount = 10, pageSize = 10))
    }

    @Test fun officialHtmlSearchFallbackSuppliesResultsOnlyWhenNativeApiIsEmpty() {
        val native = NetworkSiteSearchAdapters.SearchPage(
            videos = listOf(NetworkVideo("native", "官方 API", "https://v.qq.com/x/cover/a/b.html", siteId = "tencent")),
            hasNext = false
        )
        val html = NetworkSiteSearchAdapters.SearchPage(
            videos = listOf(NetworkVideo("html", "官方网页", "https://v.qq.com/x/cover/c/d.html", siteId = "tencent")),
            hasNext = true
        )

        assertEquals(listOf("native"), NetworkSiteSearchAdapters.useOfficialHtmlFallback(native, html).videos.map { it.id })
        assertEquals(listOf("html"), NetworkSiteSearchAdapters.useOfficialHtmlFallback(
            NetworkSiteSearchAdapters.SearchPage(hasNext = true), html
        ).videos.map { it.id })
        assertTrue(NetworkSiteSearchAdapters.useOfficialHtmlFallback(
            NetworkSiteSearchAdapters.SearchPage(hasNext = true), html
        ).hasNext)
    }

    @Test fun officialSearchRendererKeepsProviderResultsWithoutExactQueryTextAndDropsCounters() {
        val bilibili = NetworkSites.defaults.first { it.id == "bilibili" }
        val rows = listOf(
            NetworkVideo(
                "counter", "19.3\u4e07 5 33:58:57", "https://www.bilibili.com/video/BV1xx411c7mD",
                siteId = "bilibili"
            ),
            NetworkVideo(
                "highlight", "<em class=\"keyword\">中国好声音</em>——越剧特别版",
                "https://www.bilibili.com/bangumi/play/ss43731", siteId = "bilibili"
            ),
            NetworkVideo(
                "other", "我是歌手现场", "https://www.bilibili.com/video/BV1yy411c7mD",
                siteId = "bilibili"
            )
        )

        val result = filterRelevantOfficialSearchResults(bilibili, "中国好声音", rows)

        assertEquals(listOf("highlight", "other"), result.map { it.id })
        assertEquals("中国好声音——越剧特别版", result.first().title)
    }

    @Test fun officialSearchCardsWinAndKeepWebsiteOrderWhileNativeDataFillsMissingMetadata() {
        val site = NetworkSites.defaults.first { it.id == "tencent" }
        val officialUrl = "https://v.qq.com/x/cover/fixture/episode.html"
        val providerResults = listOf(
            NetworkVideo("api-first", "API title", "$officialUrl?source=api", episodeCount = 42,
                durationSeconds = 7200, siteId = "tencent"),
            NetworkVideo("api-second", "API second title", "https://v.qq.com/x/cover/second/episode.html?source=api",
                durationSeconds = 7200, siteId = "tencent"),
            NetworkVideo("api-only", "Not on this page", "https://v.qq.com/x/cover/other/episode.html", siteId = "tencent")
        )
        val officialResults = listOf(
            NetworkVideo("web-first", "Website title", "$officialUrl?from=card", episodeCount = 36,
                durationSeconds = 5400, siteId = "tencent", searchSiteId = "tencent"),
            NetworkVideo("web-second", "Second website result", "https://v.qq.com/x/cover/second/episode.html",
                siteId = "tencent", searchSiteId = "tencent")
        )

        val selected = NetworkOfficialSearchPolicy.selectResults(site, providerResults, officialResults)

        assertEquals(listOf("web-first", "web-second"), selected.map { it.id })
        assertEquals("Website title", selected.first().title)
        assertEquals(36, selected.first().episodeCount)
        assertEquals(5400L, selected.first().durationSeconds)
        assertEquals(7200L, selected.last().durationSeconds)
    }

    @Test fun apiFallbackKeepsOnlySelectedProviderPages() {
        val site = NetworkSites.defaults.first { it.id == "tencent" }
        val selectedSiteResult = NetworkVideo(
            "tencent-result", "Selected site", "https://v.qq.com/x/cover/fixture.html",
            siteId = "tencent", searchSiteId = "tencent"
        )
        val aggregateResult = NetworkVideo(
            "catalog-result", "Catalog result", "https://catalog.example/video/1",
            siteId = "wsyzy", searchSiteId = "tencent"
        )
        val otherProviderResult = NetworkVideo(
            "other-result", "Other provider", "https://www.iqiyi.com/v_fixture.html",
            siteId = "iqiyi", searchSiteId = "tencent"
        )

        val selected = NetworkOfficialSearchPolicy.selectResults(
            site,
            listOf(selectedSiteResult, aggregateResult, otherProviderResult),
            emptyList()
        )

        assertEquals(listOf("tencent-result"), selected.map { it.id })
    }

    @Test fun officialCardMetadataParsesEpisodeTotalsAndDurations() {
        assertEquals(36, NetworkOfficialSearchPolicy.parseEpisodeCount("\u66f4\u65b0\u81f3 36 \u96c6"))
        assertEquals(40, NetworkOfficialSearchPolicy.parseEpisodeCount("\u5168 40 \u671f"))
        assertEquals(40, NetworkOfficialSearchPolicy.parseEpisodeCount("40 \u96c6\u5b8c\u7ed3"))
        assertEquals(5400L, NetworkOfficialSearchPolicy.parseDurationSeconds("01:30:00"))
        assertEquals(3723L, NetworkOfficialSearchPolicy.parseDurationSeconds("1:02:03"))
        assertEquals(150L, NetworkOfficialSearchPolicy.parseDurationSeconds("\u65f6\u957f\uff1a02:30"))
        assertEquals(120L, NetworkOfficialSearchPolicy.parseDurationSeconds("2\u5206\u949f"))
        assertTrue(NetworkOfficialSearchPolicy.isMetadataOnlyTitle("40\u96c6"))
        assertEquals(0L, NetworkOfficialSearchPolicy.parseDurationSeconds("2024-01-02 10:20"))
    }

    @Test fun searchIdentityRemovesTrackingButRetainsProviderContentIds() {
        val first = NetworkCatalog.stableSearchIdentity("https://v.youku.com/video?vid=XNDI&spm=home.card")
        val sameVideo = NetworkCatalog.stableSearchIdentity("https://v.youku.com/video?spm=search.result&vid=XNDI")
        val otherVideo = NetworkCatalog.stableSearchIdentity("https://v.youku.com/video?vid=XNDM&spm=home.card")

        assertEquals(first, sameVideo)
        assertFalse(first == otherVideo)
    }

    @Test fun officialSearchRendererRejectsEpisodeNumbersAsIqiyiSearchResults() {
        val iqiyi = NetworkSites.defaults.first { it.id == "iqiyi" }
        val rows = listOf(
            NetworkVideo("ep36", "36", "https://www.iqiyi.com/v_episode36.html", siteId = "iqiyi"),
            NetworkVideo("series", "少年包青天", "https://www.iqiyi.com/a_album123.html", siteId = "iqiyi")
        )

        assertEquals(
            listOf("series"),
            filterRelevantOfficialSearchResults(iqiyi, "少年包青天", rows).map { it.id }
        )
    }

    @Test fun iqiyiOfficialSearchPageIdCanHydrateEpisodesAndFallBackToParsedPageRows() {
        val site = NetworkSites.defaults.first { it.id == "iqiyi" }
        val video = NetworkVideo("iqiyi:html", "少年包青天", "https://www.iqiyi.com/a_album123.html", siteId = "iqiyi")
        val pageEpisode = NetworkEpisode("page-1", "第1集", "https://www.iqiyi.com/v_episode1.html")

        assertEquals("album123", NetworkSearchStrategy_Iqiyi.iqiyiAlbumId(video.url))
        assertEquals(
            listOf(pageEpisode),
            NetworkSearchStrategy_Iqiyi.detailPolicy.assembleEpisodes(
                site, video, emptyList(), listOf(pageEpisode), nativeProvider = true
            )
        )
    }

    @Test fun htmlSearchTitleDropsStandaloneAccessBadgeText() {
        val site = NetworkSite("fixture", "Fixture", "https://provider.example/", "https://provider.example/search?q={query}")
        val page = Jsoup.parse(
            "<article><a href='/watch/1'><h3>我的歌手</h3><span class='badge'>VIP</span></a></article>",
            "https://provider.example/search?q=歌手"
        )

        val result = NetworkCatalog.parse(site, page.baseUri(), page).single()

        assertEquals("我的歌手", result.title)
    }

    @Test fun searchQueryExtractionRemovesYoukuRoutePrefixBeforeDecoding() {
        assertEquals("我是歌手", NetworkCatalog.extractSearchQuery("https://so.youku.com/search_video/q_%E6%88%91%E6%98%AF%E6%AD%8C%E6%89%8B"))
        assertEquals("中国好声音", NetworkCatalog.extractSearchQuery("https://so.youku.com/search_video/q_%E4%B8%AD%E5%9B%BD%E5%A5%BD%E5%A3%B0%E9%9F%B3"))
    }

    @Test fun queryParametersAreDecodedWithoutChangingTheirText() {
        assertEquals("少年包青天", NetworkCatalog.extractSearchQuery("https://example.test/search?keyword=%E5%B0%91%E5%B9%B4%E5%8C%85%E9%9D%92%E5%A4%A9"))
    }

    @Test fun searchUrlReplacesConfiguredPageInsteadOfAppendingAConflictingOne() {
        val configured = NetworkSite("fixture", "Fixture", "https://example.test", "https://example.test/search?q={query}&page=1#results")
        val pageToken = configured.copy(searchTemplate = "https://example.test/search?q={query}&page={page}")

        assertEquals("https://example.test/search?q=test&page=1#results", configured.searchUrl("test", 1))
        assertEquals("https://example.test/search?q=test&page=2#results", configured.searchUrl("test", 2))
        assertEquals("https://example.test/search?q=test&page=2", pageToken.searchUrl("test", 2))
    }

    @Test fun searchPageNumberRecognizesProviderSpecificQueryNames() {
        assertEquals(3, NetworkCatalog.extractSearchPage("https://example.test/search?q=x&p=3"))
        assertEquals(4, NetworkCatalog.extractSearchPage("https://example.test/search?q=x&pageNo=4"))
        assertEquals(5, NetworkCatalog.extractSearchPage("https://example.test/search?q=x&currentPage=5"))
    }

    @Test fun officialSearchFallbackAcceptsOnlyProviderVideoRoutes() {
        val sites = NetworkSites.defaults.associateBy { it.id }
        val validPages = mapOf(
            "youku" to "https://v.youku.com/v_show/id_Xabc.html",
            "iqiyi" to "https://www.iqiyi.com/a_19abc.html",
            "tencent" to "https://v.qq.com/x/cover/abc/def.html",
            "mango" to "https://www.mgtv.com/b/123/456.html",
            "bilibili" to "https://www.bilibili.com/video/BV1abc"
        )

        validPages.forEach { (siteId, url) ->
            assertTrue("$siteId official video route", NetworkCatalog.isOfficialSearchVideoPage(sites.getValue(siteId), url))
        }
        assertFalse(NetworkCatalog.isOfficialSearchVideoPage(sites.getValue("iqiyi"), "https://v.qq.com/x/cover/abc/def.html"))
        assertFalse(NetworkCatalog.isOfficialSearchVideoPage(sites.getValue("iqiyi"), "https://www.iqiyi.com/search/少年包青天"))
    }

    @Test fun providerMembershipGateIsRecognizedWithoutTreatingGenericVipCopyAsABlock() {
        val membership = Jsoup.parse("<div class='vip-dialog'>会员专享，登录后观看</div>")
        val promotional = Jsoup.parse("<footer>开通VIP享受更多服务</footer>")
        assertTrue(NetworkAccessMetadata.restriction(membership).contains("会员权限"))
        assertEquals("", NetworkAccessMetadata.restriction(promotional))
    }

    @Test fun explicitFreeAccessFlagsDoNotBecomeVipAndRemainClassified() {
        val free = JSONObject().put("isVip", false).put("payMark", 0).put("accessLabel", "免费")
        val gated = JSONObject().put("isVip", true)

        assertFalse(NetworkAccessMetadata.hasExplicitVipFlag(free))
        assertTrue(NetworkAccessMetadata.hasAccessClassification(free))
        assertTrue(NetworkAccessMetadata.hasExplicitVipFlag(gated))
    }

    @Test fun nestedRecommendationVipFlagDoesNotMarkCurrentResultButExplicitAccessObjectDoes() {
        val mixedCard = JSONObject().put("title", "我是歌手")
            .put("recommendations", org.json.JSONArray().put(JSONObject().put("isVip", true)))
        val explicitAccess = JSONObject().put("accessInfo", JSONObject().put("is_vip", 1))

        assertFalse(NetworkAccessMetadata.hasExplicitVipFlag(mixedCard))
        assertTrue(NetworkAccessMetadata.hasExplicitVipFlag(explicitAccess))
    }

    @Test fun tencentRecommendationVipMetadataDoesNotMarkItsPublicEpisode() {
        val episode = JSONObject().put("id", "ep-1").put("title", "第1期")
            .put("url", "https://v.qq.com/x/cover/show/ep-1.html")
        val info = JSONObject().put("id", "show-1").put("title", "我是歌手")
            .put("subjectDoc", JSONObject().put("title", "我是歌手")
                .put("recommendations", org.json.JSONArray().put(JSONObject().put("isVip", true))))
            .put("episodeSites", org.json.JSONArray().put(JSONObject().put("episodeInfoList", org.json.JSONArray().put(episode))))
        val payload = JSONObject().put("data", JSONObject().put("normalList", JSONObject()
            .put("itemList", org.json.JSONArray().put(JSONObject().put("videoInfo", info)))))

        val result = NetworkSiteSearchAdapters.parseTencent(payload).single()

        assertFalse(result.episodes.single().vipRequired)
        assertFalse(result.episodes.single().accessClassified)
    }

    @Test fun tencentEpisodeFreeFlagOverridesVipSeriesBadge() {
        val episode = JSONObject().put("id", "ep-free").put("title", "第1期")
            .put("url", "https://v.qq.com/x/cover/show/ep-free.html")
            .put("isVip", false).put("payMark", 0)
        val info = JSONObject().put("id", "show-1").put("title", "我是歌手")
            .put("isVip", true)
            .put("episodeSites", org.json.JSONArray().put(JSONObject().put("episodeInfoList", org.json.JSONArray().put(episode))))
        val payload = JSONObject().put("data", JSONObject().put("normalList", JSONObject()
            .put("itemList", org.json.JSONArray().put(JSONObject().put("videoInfo", info)))))

        val result = NetworkSiteSearchAdapters.parseTencent(payload).single()

        assertTrue(result.vipRequired)
        assertFalse(result.episodes.single().vipRequired)
        assertTrue(result.episodes.single().accessClassified)
    }

    @Test fun expiredYoukuCopyrightMetadataDoesNotBlockPublicEpisodeDiscovery() {
        val page = Jsoup.parse(
            "<script>window.__INITIAL_DATA__={\"copyright_status\":\"expired\"}</script>",
            "https://v.youku.com/v_show/id_test.html"
        )
        assertEquals("", NetworkAccessMetadata.restriction(page))
    }

    @Test fun tencentSeriesSearchCardFromAreaBoxPrecedesItsStandaloneClipResults() {
        val series = JSONObject()
            .put("doc", JSONObject().put("id", "mzc002001bk7moh"))
            .put("videoInfo", JSONObject()
                .put("title", "现在就出发 第4季")
                .put("viewType", 25)
                .put("subjectDoc", JSONObject().put("videoNum", 10)))
        val clip = JSONObject()
            .put("doc", JSONObject().put("id", "clip-video-id"))
            .put("videoInfo", JSONObject().put("title", "现在就出发 第4季片段"))
        val payload = JSONObject().put("data", JSONObject()
            .put("areaBoxList", JSONArray().put(JSONObject()
                .put("boxId", "MainNeed")
                .put("itemList", JSONArray().put(series))))
            .put("normalList", JSONObject().put("itemList", JSONArray().put(clip))))

        val results = NetworkSiteSearchAdapters.parseTencent(payload)

        assertEquals(2, results.size)
        assertEquals("现在就出发 第4季", results.first().title)
        assertEquals("https://v.qq.com/x/cover/mzc002001bk7moh.html", results.first().url)
        assertEquals("mzc002001bk7moh", results.first().episodeCollectionId)
        assertEquals(10, results.first().episodeCount)
    }

    @Test fun tencentOfficialDetailEpisodesReplaceMixedSearchPreviews() {
        val details = listOf(
            NetworkEpisode("official-1", "第1期", "https://v.qq.com/x/cover/season/official-1.html"),
            NetworkEpisode("official-2", "第2期", "https://v.qq.com/x/cover/season/official-2.html")
        )
        val previews = details + NetworkEpisode(
            "clip", "节目花絮", "https://v.qq.com/x/cover/season/clip.html"
        )

        val selected = NetworkSearchStrategy_Tencent.selectTencentEpisodeSource(details, previews)
        val assembled = NetworkSearchStrategy_Tencent.detailPolicy.assembleEpisodes(
            NetworkSites.defaults.first { it.id == "tencent" },
            NetworkVideo("series", "Series", "https://v.qq.com/x/cover/series.html", siteId = "tencent"),
            details,
            previews,
            nativeProvider = true
        )

        assertEquals(details.map { it.pageUrl }, selected.map { it.pageUrl })
        assertEquals(details.map { it.pageUrl }, assembled.map { it.pageUrl })
        assertEquals(previews.map { it.pageUrl }, NetworkSearchStrategy_Tencent.selectTencentEpisodeSource(emptyList(), previews).map { it.pageUrl })
    }

    @Test fun providerVerificationPageIsReportedAsAnAccessRequirement() {
        val page = Jsoup.parse(
            "<html><head><title>验证页面/Verification Page</title></head><body><div class='cf-browser-verification'>请点击下面按钮以继续访问</div></body></html>"
        )

        val restriction = NetworkAccessMetadata.restriction(page)

        assertTrue(restriction.contains("访问验证"))
    }

    @Test fun explicitProviderPlaybackRestrictionIsReported() {
        val page = Jsoup.parse("<div class='play-restrict'>该内容不可在当前地区播放</div>")
        assertTrue(NetworkAccessMetadata.restriction(page).contains("地区限制"))
    }

    @Test fun adaptiveMediaTypeIsDetectedFromSignedUrlPath() {
        assertEquals(androidx.media3.common.MimeTypes.APPLICATION_M3U8, networkMediaMimeType("https://cdn.example/master.m3u8?token=hidden"))
        assertEquals(androidx.media3.common.MimeTypes.APPLICATION_MPD, networkMediaMimeType("https://cdn.example/manifest.mpd?token=hidden"))
        assertEquals(null, networkMediaMimeType("https://cdn.example/movie.mp4?token=hidden"))
    }

    @Test fun bilibiliSearchDoesNotTreatEpisodeCountInTheTitleAsOfficialEpisodeMetadata() {
        val item = org.json.JSONObject()
            .put("title", "少年包青天 全40集")
            .put("bvid", "BV1Test")
            .put("season_id", "998877")
            .put("index_show", "全40集")
        val payload = org.json.JSONObject().put("data", org.json.JSONObject().put("result", org.json.JSONArray().put(
            org.json.JSONObject().put("result_type", "video").put("data", org.json.JSONArray().put(item))
        )))

        val result = NetworkSiteSearchAdapters.parseBilibili(payload).single()

        assertEquals("https://www.bilibili.com/video/BV1Test", result.url)
        assertEquals("A promotional title is not a verified episode list", 0, result.episodeCount)
        assertEquals("", result.episodeCollectionId)
    }

    @Test fun bilibiliPopularCardsUseVideoMetadataAndIgnoreActionText() {
        val payload = org.json.JSONObject().put("data", org.json.JSONObject().put("list", org.json.JSONArray().put(
            org.json.JSONObject()
                .put("bvid", "BV1Test")
                .put("title", "<em class='keyword'>公开</em>推荐视频")
                .put("pic", "//i0.hdslb.com/bfs/archive/poster.jpg")
                .put("desc", "公开简介")
                .put("duration", "08:30")
        )))

        val result = NetworkSearchStrategy_Bilibili.parseBilibiliPopular(payload).single()

        assertEquals("公开推荐视频", result.title)
        assertEquals("https://www.bilibili.com/video/BV1Test/", result.url)
        assertEquals("https://i0.hdslb.com/bfs/archive/poster.jpg", result.poster)
        assertEquals("bilibili", result.siteId)
        assertEquals(510L, result.durationSeconds)
    }

    @Test fun youkuNativeShowCardUsesItsOfficialShowIdentityWhenPlayActionIsNativeOnly() {
        val payload = org.json.JSONObject("""{"pageComponentList":[{"commonData":{"showId":"3b626c0abdc711e2a19e","realShowId":"3b626c0abdc711e2a19e","episodeTotal":12,"isYouku":1,"titleDTO":{"displayName":"中国好声音 2013"},"posterDTO":{"iconCorner":{"tagText":"VIP"}},"action":{"value":"youku://play?showid=3b626c0abdc711e2a19e"},"leftButtonDTO":{"action":{"value":null}}}}]}""")

        val result = NetworkSiteSearchAdapters.parseYouku(payload).single()

        assertEquals("https://www.youku.com/show_page/id_3b626c0abdc711e2a19e.html", result.url)
        assertEquals(12, result.episodeCount)
        assertEquals("youku", result.siteId)
        assertTrue("VIP requirement from the official card must remain explicit", result.vipRequired)
        assertTrue("Search summaries must not fabricate episode URLs", result.episodes.isEmpty())
    }

    @Test fun youkuVarietySearchComponentProvidesOfficialEpisodePreviewLinks() {
        val payload = org.json.JSONObject(
            """{"pageComponentList":[{"commonData":{"showId":"show-2013","realShowId":"show-2013","episodeTotal":12,"isYouku":1,"titleDTO":{"displayName":"中国好声音 2013"}},"componentMap":{"1027":{"data":[{"showId":"show-2013","episodeTotal":12,"isYouku":1,"titleDTO":{"displayName":"中国好声音 2013"}}]},"1052":{"componentId":"EpisodesVariety","data":[{"videoId":"Xepisode01","title":"现场演唱片段","iconCorner":{"tagText":"VIP"}},{"videoId":"Xepisode02","title":"导师舞台片段"}]}}}]}"""
        )

        val result = NetworkSiteSearchAdapters.parseYouku(payload).single()

        assertEquals("show-2013", result.episodeCollectionId)
        assertEquals(
            listOf("https://v.youku.com/v_show/id_Xepisode01.html", "https://v.youku.com/v_show/id_Xepisode02.html"),
            result.episodes.map { it.pageUrl }
        )
        assertTrue("Provider membership metadata must be kept on each episode", result.episodes.first().vipRequired)
    }

    private val site = NetworkSite("fixture", "Fixture", "https://video.example/", "https://video.example/search?q={query}")

    @Test fun youkuSearchHtmlFallbackKeepsOnlyOfficialYoukuResultLinks() {
        val url = "https://so.youku.com/search_video/q_中国好声音"
        val document = Jsoup.parse(
            """<ul class="search-list"><li><a href="https://v.youku.com/v_show/id_Xa1b2c3d4.html" title="中国好声音精选"><img src="https://ykimg.example/poster.jpg"></a></li><li><a href="https://v.qq.com/x/cover/abc.html" title="中国好声音转播"></a></li></ul>""",
            url
        )

        val results = NetworkSiteSearchAdapters.parseYoukuSearchFallback(document, url)

        assertEquals(1, results.size)
        assertEquals("youku", results.single().siteId)
        assertTrue(results.single().url.startsWith("https://v.youku.com/"))
    }

    @Test fun youkuSearchFallbackUsesTheSelectedPublicClipInsteadOfAnUnrelatedCodeTitle() {
        val url = "https://so.youku.com/search_video/q_我是歌手"
        val document = Jsoup.parse(
            """<a href="//v.youku.com/video?&amp;vid=XNjEyMTczODY1Mg==&amp;playMode=pugv" title="邓紫棋《泡沫》2014《我是歌手》第二季"></a>
               <a href="https://v.youku.com/v_show/id_Xother.html" title="cskj95333"></a>""",
            url
        )

        val results = NetworkSiteSearchAdapters.parseYoukuSearchFallback(document, url)

        assertEquals(1, results.size)
        assertEquals("https://v.youku.com/v_show/id_XNjEyMTczODY1Mg==.html", results.single().url)
        assertTrue(results.single().title.contains("我是歌手"))
    }

    @Test fun youkuSearchFallbackAcceptsCanonicalEpisodeVideoLinks() {
        val url = "https://so.youku.com/search_video/q_中国好声音"
        val document = Jsoup.parse(
            """<a href="https://v.youku.com/v_show/id_Xabc123.html" title="中国好声音现场回顾"></a>""",
            url
        )

        val result = NetworkSiteSearchAdapters.parseYoukuSearchFallback(document, url).single()

        assertEquals("https://v.youku.com/v_show/id_Xabc123.html", result.url)
        assertEquals("中国好声音现场回顾", result.title)
    }

    @Test fun youkuSearchFallbackReadsTheOfficialSeriesAndEpisodesFromHydration() {
        val url = "https://so.youku.com/search_video/q_我是歌手"
        val document = Jsoup.parse(
            """<script>window.__INITIAL_DATA__ = {"data":{"nodes":[{"nodes":[{"data":{"showId":"singer-show","isYouku":1,"episodeCollect":71,"titleDTO":{"displayName":"我是歌手"}}},{"nodes":[{"data":{"videoId":"Xepisode01","title":"第1期：歌手舞台","orderStage":1}}]}]}]}};</script>""",
            url
        )

        val result = NetworkSiteSearchAdapters.parseYoukuSearchFallback(document, url).single()

        assertEquals("我是歌手", result.title)
        assertEquals("https://www.youku.com/show_page/id_singer-show.html", result.url)
        assertEquals(71, result.episodeCount)
        assertEquals("https://v.youku.com/v_show/id_Xepisode01.html", result.episodes.single().pageUrl)
    }

    @Test fun iqiyiExactAlbumPreviewBeatsAOneRowNavigationResponse() {
        val provider = NetworkSites.defaults.first { it.id == "iqiyi" }
        val numbered = (1..8).map { number ->
            NetworkEpisode("iqiyi:album:$number", "中国好声音精编版 第${number}期", "https://www.iqiyi.com/v_$number.html")
        }
        val special = NetworkEpisode("iqiyi:album:special", "中国好声音精编版 澳门演唱会", "https://www.iqiyi.com/v_special.html")
        val preview = listOf(special) + numbered.reversed()
        val album = NetworkVideo("iqiyi:album", "中国好声音精编版", "https://www.iqiyi.com/a_album.html",
            siteId = "iqiyi", episodes = preview)
        val navigation = listOf(NetworkEpisode("iqiyi:album:navigation", "专辑首页", album.url))

        assertEquals(numbered + special, NetworkCatalog.selectIqiyiEpisodeCandidates(provider, album, navigation))
        assertEquals(navigation, NetworkCatalog.selectIqiyiEpisodeCandidates(provider,
            album.copy(episodes = preview.map { it.copy(pageUrl = "https://other.example/v_1.html") }), navigation))
    }

    @Test fun nativeSearchKeepsProviderResultsWithoutFilteringShortenedDisplayTitles() {
        val result = NetworkVideo("youku:show", "包青天", "https://www.youku.com/show_page/id_show.html", siteId = "youku")
        val unrelatedProvider = NetworkVideo("tencent:show", "少年包青天", "https://v.qq.com/x/cover/id.html", siteId = "tencent")

        val selected = NetworkSiteSearchAdapters.selectProviderSearchResults("youku", listOf(result, unrelatedProvider))

        assertEquals(listOf(result), selected)
    }

    @Test fun groupedBilibiliEpisodeLabelsAreNotExposedAsSingleEpisodeLinks() {
        assertTrue(NetworkCatalog.isGroupedEpisodeLabel("少年包青天 1-5集"))
        assertTrue(NetworkCatalog.isGroupedEpisodeLabel("第6—10集"))
        assertFalse(NetworkCatalog.isGroupedEpisodeLabel("第6集"))
        assertFalse("Season spans are not episode ranges", NetworkCatalog.isGroupedEpisodeLabel("中国好声音1-5季 经典歌曲合集"))
    }

    @Test fun nativeProviderPipelineHasIndependentAdaptersForEachConfiguredPlatform() {
        assertEquals(setOf("youku", "iqiyi", "tencent", "mango", "bilibili"), NetworkSiteSearchAdapters.providerSiteIds())
        assertTrue("custom websites stay on the generic HTML pipeline", "fixture" !in NetworkSiteSearchAdapters.providerSiteIds())
    }

    @Test fun accessMetadataKeepsMembershipRestrictionsSeparateFromFreeEpisodes() {
        assertTrue(NetworkAccessMetadata.requiresVip("VIP 免费试看"))
        assertTrue(NetworkAccessMetadata.requiresVip(org.json.JSONObject().put("payMark", 1)))
        assertTrue(NetworkAccessMetadata.requiresVip(org.json.JSONObject().put("accessInfo", org.json.JSONObject().put("is_vip", 1))))
        assertTrue(NetworkAccessMetadata.requiresVip(org.json.JSONObject().put("vip_required", "Y")))
        assertTrue(NetworkAccessMetadata.requiresVip(org.json.JSONObject().put("member_only", "yes")))
        assertFalse(NetworkAccessMetadata.requiresVip(org.json.JSONObject().put("payMark", 0)))
        assertFalse(NetworkAccessMetadata.requiresVip(org.json.JSONObject().put("isVipEpisode", false)))
        assertFalse(NetworkAccessMetadata.requiresVip("非VIP剧集"))
        assertFalse(NetworkAccessMetadata.requiresVip("免费观看"))
    }

    @Test fun publicPlaybackReportsAuthenticationAndCopyrightHttpGates() {
        assertTrue(NetworkAccessMetadata.restrictionForHttpStatus(401).contains("登录"))
        assertTrue(NetworkAccessMetadata.restrictionForHttpStatus(403).contains("授权"))
        assertTrue(NetworkAccessMetadata.restrictionForHttpStatus(451).contains("版权"))
        assertEquals("", NetworkAccessMetadata.restrictionForHttpStatus(404))
    }

    @Test fun webPlayerPrefersCompleteManifestsAndRejectsPagesAndTransportSegments() {
        val selected = NetworkMediaCandidates.select(
            activeVideoUrl = "blob:https://video.example/player/stream",
            resourceUrls = listOf(
                "https://cdn.example/chunk-0001.ts?token=public",
                "https://cdn.example/episode.mp4?token=public",
                "https://cdn.example/master.m3u8?token=public",
                "https://video.example/episode/123",
                "blob:https://video.example/player/stream"
            )
        )

        assertEquals(
            listOf("https://cdn.example/master.m3u8?token=public", "https://cdn.example/episode.mp4?token=public"),
            selected
        )
        assertFalse(NetworkMediaCandidates.isPublicMedia("https://cdn.example/chunk-0001.ts?token=public"))
        assertFalse(NetworkMediaCandidates.isPublicMedia("https://video.example/episode/123"))
        assertFalse(NetworkMediaCandidates.isPublicMedia("blob:https://video.example/player/stream"))
    }

    @Test fun webPlayerKeepsActiveDirectVideoAheadOfPreloadedAdResources() {
        val selected = NetworkMediaCandidates.select(
            activeVideoUrl = "https://content.example/show-episode.m3u8?token=public",
            resourceUrls = listOf("https://ads.example/spot.mp4", "https://content.example/show-episode.m3u8?token=public")
        )

        assertEquals("https://content.example/show-episode.m3u8?token=public", selected.first())
    }

    @Test fun playingParserFrameCanPromoteItsCapturedMediaWhenDomIsCrossOrigin() {
        val candidates = listOf(
            "https://cdn.example/ad.mp4",
            "https://cdn.example/episode.m3u8"
        )

        assertEquals(
            "https://cdn.example/episode.m3u8",
            NetworkMediaCandidates.selectCapturedParserMedia(
                isParserPage = true,
                playbackActive = true,
                resourceUrls = candidates
            )
        )
        assertEquals(
            null,
            NetworkMediaCandidates.selectCapturedParserMedia(
                isParserPage = false,
                playbackActive = true,
                resourceUrls = candidates
            )
        )
        assertEquals(
            null,
            NetworkMediaCandidates.selectCapturedParserMedia(
                isParserPage = true,
                playbackActive = false,
                resourceUrls = candidates
            )
        )
    }

    @Test fun playbackTrafficRecognizesCrossOriginMediaManifestsAndSegments() {
        assertTrue(NetworkMediaCandidates.isPlaybackTraffic("https://parser.example/master.m3u8"))
        assertTrue(NetworkMediaCandidates.isPlaybackTraffic("https://cdn.example/segment-42.ts?token=public"))
        assertTrue(NetworkMediaCandidates.isPlaybackTraffic("https://cdn.example/audio-42.m4s"))
        assertFalse(NetworkMediaCandidates.isPlaybackTraffic("https://parser.example/player.js"))
        assertFalse(NetworkMediaCandidates.isPlaybackTraffic("blob:https://parser.example/stream"))
    }

    @Test fun extractsNativeVideoCardsWithTitlePosterAndCanonicalLink() {
        val page = Jsoup.parse(
            """
            <article class="video-card"><a href="/watch/42"><img src="/covers/42.jpg" alt="Public Film"><h2>Public Film</h2></a><p>Public description</p></article>
            <script type="application/ld+json">{"@type":"VideoObject","name":"Structured Film","url":"https://video.example/watch/43","contentUrl":"https://cdn.example/43.mp4","thumbnailUrl":"https://video.example/43.jpg"}</script>
            """.trimIndent(), "https://video.example/search?q=film"
        )
        val result = NetworkCatalog.parse(site, "https://video.example/search?q=film", page)
        assertEquals(2, result.size)
        val publicFilm = result.first { it.title == "Public Film" }
        assertEquals("https://video.example/covers/42.jpg", publicFilm.poster)
        assertTrue(result.any { it.title == "Structured Film" })
        assertEquals("https://cdn.example/43.mp4", NetworkCatalog.findStructuredMedia(page))
    }

    @Test fun doesNotTreatArbitraryPageScriptsOrAdFramesAsMediaLinks() {
        val page = Jsoup.parse(
            """
            <iframe src="https://ads.example/promo"></iframe>
            <script>var adVideo = "https://ads.example/promo.mp4";</script>
            """.trimIndent(), "https://video.example/watch/1"
        )
        assertEquals("", NetworkCatalog.findStructuredMedia(page))
        assertEquals("", NetworkCatalog.findInlineMedia(page))
        val selected = Jsoup.parse(
            """<script>window.player = {playUrl:"https://cdn.example/episode.mp4"}; var ad = "https://ads.example/promo.mp4";</script>""",
            "https://video.example/watch/1"
        )
        assertEquals("https://cdn.example/episode.mp4", NetworkCatalog.findInlineMedia(selected))
    }

    @Test fun everyBuiltInSiteHasIndependentDetailEpisodeRules() {
        val fixtures = mapOf(
            "iqiyi" to "<div class='qy-episode'><a href='/play/iqiyi'>iQIYI Episode</a></div><div class='iqp-playbox'><video src='https://cdn.example/iqiyi.mp4'></video></div>",
            "tencent" to "<div class='episode_list'><a href='/play/tencent'>Tencent Episode</a></div><div class='txp_video_container'><video src='https://cdn.example/tencent.m3u8'></video></div>",
            "youku" to "<div class='anthology-content'><a href='/play/youku'>Youku Episode</a></div><div class='yk-player'><video src='https://cdn.example/youku.mp4'></video></div>",
            "mango" to "<div class='episode-box'><a href='/play/mango'>Mango Episode</a></div><div class='mgtv-player'><video src='https://cdn.example/mango.mpd'></video></div>",
            "bilibili" to "<div id='multi_page'><a href='/play/bilibili'>Bilibili Episode</a></div><div class='bpx-player-video-wrap'><video src='https://cdn.example/bilibili.mp4'></video></div>"
        )
        val siteIds = fixtures.keys
        assertEquals(siteIds, NetworkSiteAdapters.builtInSiteIds())
        siteIds.forEach { id ->
            val site = NetworkSite(id, id, "https://video.example/", "https://video.example/search?q={query}")
            val fixture = Jsoup.parse("<html><head><meta property='og:description' content='Public series description'></head><body><h1>Series Detail</h1>${fixtures.getValue(id)}</body></html>", "https://video.example/detail/1")
            val source = NetworkVideo("series", "Series", fixture.baseUri())
            val detail = NetworkCatalog.parseDetail(site, source, fixture)
            assertEquals("$id detail title", "Series Detail", detail.video.title)
            assertEquals("$id description", "Public series description", detail.description)
            assertEquals("$id episode rule", listOf("${idToDisplayName(id)} Episode"), detail.episodes.map { it.title })
            assertEquals("$id episode URL", "https://video.example/play/$id", detail.episodes.single().pageUrl)
            val extension = when (id) { "tencent" -> "m3u8"; "mango" -> "mpd"; else -> "mp4" }
            assertEquals("$id media rule", "https://cdn.example/$id.$extension", NetworkCatalog.extractPublicMedia(site, fixture))
        }
    }

    @Test fun iqiyiEpisodeEndpointExpandsAllEpisodesAndDropsMoreControlRows() {
        val rows = org.json.JSONArray()
        repeat(45) { index -> rows.put(org.json.JSONObject()
            .put("tvId", "tv-$index")
            .put("name", "Episode ${index + 1}")
            .put("playUrl", "http://www.iqiyi.com/v_episode$index.html")
            .put("payMark", if (index == 10) 1 else 0)
            .put("isEnabled", true))
        }
        rows.put(org.json.JSONObject().put("tvId", "more").put("name", "更多").put("playUrl", "https://www.iqiyi.com/more.html"))
        val payload = org.json.JSONObject().put("code", "A00000").put("data", org.json.JSONObject()
            .put("total", 45).put("epsodelist", rows))
        val episodes = NetworkSiteSearchAdapters.parseIqiyiEpisodes(payload, "90117301")
        assertEquals(45, episodes.size)
        assertEquals("Episode 1", episodes.first().title)
        assertEquals("Episode 45", episodes.last().title)
        assertTrue(episodes.none { it.title == "更多" })
    }

    @Test fun youkuPublicUpsResponseProvidesDirectPlaybackOnlyWhenItIsPublicAndComplete() {
        val response = org.json.JSONObject().put("data", org.json.JSONObject().put("stream", org.json.JSONArray()
            .put(org.json.JSONObject().put("stream_type", "hd").put("m3u8_url", "https://v.youku.com/v_show/id_Xepisode.html"))
            .put(org.json.JSONObject().put("stream_type", "hd2").put("m3u8_url", "https://vku.youku.com/hls/episode.m3u8?token=public"))))
        assertEquals("https://vku.youku.com/hls/episode.m3u8?token=public", NetworkSiteSearchAdapters.parseYoukuUpsMedia(response))
    }
    @Test fun tencentPublicPlayerMetadataBuildsOnlyAnOfficialHttpsMediaUrl() {
        val response = """QZOutputJson={"code":0,"em":0,"vl":{"vi":[{"fn":"episode.mp4","fvkey":"public-key","ul":{"ui":[{"url":"https://cdn.example/video/"}]}}]}};"""
        assertEquals(
            "https://cdn.example/video/episode.mp4?vkey=public-key",
            NetworkSiteSearchAdapters.parseTencentPublicMedia(response)
        )
        val httpCdnResponse = """QZOutputJson={"code":0,"em":0,"vl":{"vi":[{"fn":"episode.mp4","fvkey":"public-key","ul":{"ui":[{"url":"http://cdn.example/video/"}]}}]}};"""
        assertEquals(
            "https://cdn.example/video/episode.mp4?vkey=public-key",
            NetworkSiteSearchAdapters.parseTencentPublicMedia(httpCdnResponse)
        )
        assertEquals(
            "",
            NetworkSiteSearchAdapters.parseTencentPublicMedia(
                """QZOutputJson={"code":"62.6","em":62,"msg":"not available"};"""
            )
        )
    }

    @Test fun tencentPublicMediaUsesVerifiedTlsAliasAndOfficialCdnHostHeader() {
        val response = """QZOutputJson={"code":0,"em":0,"vl":{"vi":[{"fn":"episode.mp4","fvkey":"public-key","ul":{"ui":[{"url":"http://183.192.184.12/video/"},{"url":"http://video.dispatch.tc.qq.com/video/"}]}}]}};"""

        assertEquals(
            "https://video.music.tc.qq.com/video/episode.mp4?vkey=public-key",
            NetworkSiteSearchAdapters.parseTencentPublicMediaResolution(response).mediaUrl
        )
        assertEquals("video.dispatch.tc.qq.com", NetworkSiteSearchAdapters.parseTencentPublicMediaResolution(response).headers["Host"])
    }

    @Test fun tencentEpisodeIdIsReadFromTheSelectedOfficialPagePathOrQuery() {
        assertEquals("Abcdef123456", NetworkSiteSearchAdapters.tencentVideoId("https://v.qq.com/x/cover/cover-id/Abcdef123456.html"))
        assertEquals("XyZ123456789", NetworkSiteSearchAdapters.tencentVideoId("https://v.qq.com/x/cover/cover-id.html?vid=XyZ123456789"))
        assertEquals(null, NetworkSiteSearchAdapters.tencentVideoId("https://example.com/x/cover/Abcdef123456.html"))
    }

    @Test fun youkuPlaybackResolverRejectsProviderDenialsAndMultiPartGuesses() {
        val denied = org.json.JSONObject().put("data", org.json.JSONObject().put("error", org.json.JSONObject().put("code", -6004)))
        assertEquals("", NetworkSiteSearchAdapters.parseYoukuUpsMedia(denied))
        val segmented = org.json.JSONObject().put("data", org.json.JSONObject().put("stream", org.json.JSONArray()
            .put(org.json.JSONObject().put("segs", org.json.JSONArray()
                .put(org.json.JSONObject().put("cdn_url", "https://vku.youku.com/segment1.mp4"))
                .put(org.json.JSONObject().put("cdn_url", "https://vku.youku.com/segment2.mp4"))))))
        assertEquals("", NetworkSiteSearchAdapters.parseYoukuUpsMedia(segmented))
    }

    @Test fun youkuAccountPlaybackDenialIsReportedInsteadOfTreatedAsAPlayablePage() {
        val result = NetworkSiteSearchAdapters.parseYoukuUpsResolution(
            org.json.JSONObject().put("data", org.json.JSONObject().put("error", org.json.JSONObject().put("code", -6004)))
        )

        assertEquals("", result.mediaUrl)
        assertTrue("The official provider denial must be visible to the user", result.accessRestriction.contains("限制播放"))
    }

    @Test fun bilibiliPublicPlaybackAcceptsOnlyCompleteSingleFileResponses() {
        val media = "https://upos-hz-mirrorakam.akamaized.net/archive/tf/example.mp4?token=public"
        val oneFile = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("durl", org.json.JSONArray().put(org.json.JSONObject().put("url", media))))
        assertEquals(media, NetworkSiteSearchAdapters.parseBilibiliPublicMedia(oneFile))
        val multipart = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject().put("durl", org.json.JSONArray()
            .put(org.json.JSONObject().put("url", "https://upos.example/part1.mp4"))
            .put(org.json.JSONObject().put("url", "https://upos.example/part2.mp4"))))
        assertEquals("", NetworkSiteSearchAdapters.parseBilibiliPublicMedia(multipart))
        val denied = org.json.JSONObject().put("code", -10403)
        assertEquals("", NetworkSiteSearchAdapters.parseBilibiliPublicMedia(denied))
        val preview = org.json.JSONObject(oneFile.toString())
        preview.getJSONObject("data").put("is_preview", 1)
        assertEquals("", NetworkSiteSearchAdapters.parseBilibiliPublicMedia(preview))
    }

    @Test fun bilibiliDashVideoAndAudioTracksAreKeptAsOnePlayablePair() {
        val video = "https://upos-sz-mirrorbilivideo.bilivideo.com/video.m4s?token=v"
        val audio = "https://upos-sz-mirrorbilivideo.bilivideo.com/audio.m4s?token=a"
        val response = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("dash", org.json.JSONObject()
                .put("video", org.json.JSONArray().put(org.json.JSONObject().put("baseUrl", video)))
                .put("audio", org.json.JSONArray().put(org.json.JSONObject().put("baseUrl", audio)))))

        val tracks = NetworkSiteSearchAdapters.parseBilibiliPublicTracks(response)

        assertEquals(video, tracks.videoUrl)
        assertEquals(audio, tracks.audioUrl)
        assertTrue(NetworkSiteSearchAdapters.isBilibiliDashTrack(tracks.videoUrl))
        assertTrue(NetworkSiteSearchAdapters.isBilibiliDashTrack(tracks.audioUrl))
    }

    @Test fun bilibiliPrefersCompleteSingleDurlOverRawDashRepresentations() {
        val direct = "https://upos-sz-mirrorbilivideo.bilivideo.com/video.mp4?token=direct"
        val response = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("durl", org.json.JSONArray().put(org.json.JSONObject().put("url", direct)))
            .put("dash", org.json.JSONObject()
                .put("video", org.json.JSONArray().put(org.json.JSONObject().put("baseUrl", "https://upos-sz-mirrorbilivideo.bilivideo.com/video.m4s?token=v")))
                .put("audio", org.json.JSONArray().put(org.json.JSONObject().put("baseUrl", "https://upos-sz-mirrorbilivideo.bilivideo.com/audio.m4s?token=a")))))

        val tracks = NetworkSiteSearchAdapters.parseBilibiliPublicTracks(response)

        assertEquals(direct, tracks.videoUrl)
        assertEquals("", tracks.audioUrl)
    }

    @Test fun tencentDrmMetadataUsesTheSharedNativePlaybackRoute() {
        val payload = """{"code":0,"em":0,"vl":{"vi":[{"drm":1,"fn":"episode.mp4","fvkey":"public-key","ul":{"ui":[{"url":"https://cdn.example/"}]}}]}}"""

        assertEquals("https://cdn.example/episode.mp4?vkey=public-key", NetworkSiteSearchAdapters.parseTencentPublicMedia(payload))
    }

    @Test fun bilibiliPublicPageListKeepsTheSelectedPartIdentity() {
        val pages = org.json.JSONArray()
            .put(org.json.JSONObject().put("page", 1).put("cid", 101L))
            .put(org.json.JSONObject().put("page", 2).put("cid", 202L))
        assertEquals(202L, NetworkSiteSearchAdapters.bilibiliPageCid(pages, 2))
        assertEquals(null, NetworkSiteSearchAdapters.bilibiliPageCid(pages, 3))
        assertEquals(null, NetworkSiteSearchAdapters.bilibiliPageCid(null, 1))
    }

    @Test fun bilibiliPlaybackRequestsThePublicHtml5Platform() {
        val url = NetworkSiteSearchAdapters.bilibiliPublicPlayUrl("BV1abc", 123L)
        assertTrue(url.contains("bvid=BV1abc"))
        assertTrue(url.contains("cid=123"))
        assertTrue(url.contains("platform=html5"))
        assertTrue(url.contains("fnval=16"))
    }

    @Test fun bilibiliPgcEpisodeUsesThePublicEpisodePlayEndpoint() {
        val url = NetworkSiteSearchAdapters.bilibiliPgcPublicPlayUrl("987654")
        assertTrue(url.startsWith("https://api.bilibili.com/pgc/player/web/playurl?"))
        assertTrue(url.contains("ep_id=987654"))
        assertTrue(url.contains("platform=html5"))
        val response = org.json.JSONObject("""{"code":0,"result":{"durl":[{"url":"https://cdn.example/episode.mp4"}]}}""")
        assertEquals("https://cdn.example/episode.mp4", NetworkSiteSearchAdapters.parseBilibiliPublicMedia(response))
    }

    @Test fun tencentEpisodeNumberReadsChineseAndEnglishLabels() {
        assertEquals(1, NetworkSiteSearchAdapters.episodeNumber("少年包青天 第 1 集"))
        assertEquals(12, NetworkSiteSearchAdapters.episodeNumber("Episode 12"))
        assertEquals(25, NetworkSiteSearchAdapters.episodeNumber("2013/01/25期"))
    }

    @Test fun episodeMergeRemovesMoreRowsAndDuplicateUrls() {
        val result = NetworkCatalog.mergeEpisodes(listOf(
            NetworkEpisode("preview-1", "Episode 1", "https://video.example/ep1"),
            NetworkEpisode("nav", "更多", "https://video.example/more"),
            NetworkEpisode("duplicate", "Episode 1 duplicate", "https://video.example/ep1"),
            NetworkEpisode("full-2", "Episode 2", "https://video.example/ep2")
        ))
        assertEquals(listOf("Episode 1", "Episode 2"), result.map { it.title })
    }

    @Test fun followsMoreExpandAndAllLinksThenExtractsEpisodesFromEveryPage() {
        val show = NetworkSite("fixture", "Fixture", "https://video.example/", "https://video.example/search?q={query}")
        val source = NetworkVideo("show", "Show", "https://video.example/detail/show")
        val pages = mapOf(
            source.url to Jsoup.parse(
                "<h1>Show</h1><div class='episode-list'><a href='/watch/1'>Episode 1</a></div><a class='more' href='/detail/show/all'>更多</a>", source.url
            ),
            "https://video.example/detail/show/all" to Jsoup.parse(
                "<h1>Show</h1><a aria-label='展开全部' href='/detail/show/season2'>全部</a><div class='episode-list'><a href='/watch/2'>Episode 2</a></div>",
                "https://video.example/detail/show/all"
            ),
            "https://video.example/detail/show/season2" to Jsoup.parse(
                "<h1>Show</h1><div class='episode-list'><a href='/watch/3'>Episode 3</a></div><a href='https://other.example/episodes'>更多</a>",
                "https://video.example/detail/show/season2"
            )
        )
        val detailPages = NetworkCatalog.collectEpisodePages(show, source) { pages[it] }
        assertEquals(3, detailPages.flatMap { it.episodes }.map { it.pageUrl }.distinct().size)
        assertEquals(
            listOf("https://video.example/watch/1", "https://video.example/watch/2", "https://video.example/watch/3"),
            NetworkCatalog.mergeEpisodes(detailPages.flatMap { it.episodes }).map { it.pageUrl }
        )
        assertTrue(detailPages.flatMap { it.episodes }.none { it.title in setOf("更多", "全部", "展开全部") })
    }

    @Test fun tencentOfficialMoreEpisodesPageCompletesTheSearchPreview() {
        val tencent = NetworkSite("tencent", "Tencent", "https://v.qq.com/", "https://v.qq.com/x/search/?q={query}")
        val show = NetworkVideo("tencent:show", "少年包青天", "https://v.qq.com/x/cover/show.html", siteId = "tencent")
        val pages = mapOf(
            show.url to Jsoup.parse(
                "<h1>少年包青天</h1><div class='episode_list'><a href='/x/cover/show/e1.html'>第1集</a></div><a href='/x/cover/show/all.html'>更多剧集</a>",
                show.url
            ),
            "https://v.qq.com/x/cover/show/all.html" to Jsoup.parse(
                "<h1>少年包青天</h1><div class='episode_list'><a href='/x/cover/show/e2.html'>第2集</a><a href='/x/cover/show/e3.html'>第3集</a></div>",
                "https://v.qq.com/x/cover/show/all.html"
            )
        )

        val detailPages = NetworkCatalog.collectEpisodePages(tencent, show) { pages[it] }
        val combined = NetworkCatalog.mergeEpisodes(detailPages.flatMap { it.episodes })

        assertEquals(2, detailPages.size)
        assertEquals(listOf("第1集", "第2集", "第3集"), combined.map { it.title })
        assertTrue(combined.all { NetworkCatalog.isOfficialSitePage(tencent, it.pageUrl) })
    }

    @Test fun youkuDetailHydrationExtractsEveryEpisodeFromTheShowData() {
        val youku = NetworkSite("youku", "Youku", "https://www.youku.com/", "https://so.youku.com/search_video/q_{query}")
        val rows = org.json.JSONArray()
        repeat(40) { index ->
            val number = index + 1
            rows.put(org.json.JSONObject()
                .put("title", "Show $number")
                .put("stage", number)
                .put("action_type", "JUMP_TO_VIDEO")
                .put("action_value", "Xvideo$number"))
        }
        val payload = org.json.JSONObject().put("moduleList", org.json.JSONArray().put(
            org.json.JSONObject().put("components", org.json.JSONArray().put(
                org.json.JSONObject().put("itemList", rows)
            ))
        ))
        val page = Jsoup.parse(
            "<script>window.__INITIAL_DATA__ = ${payload};</script>",
            "https://v.youku.com/v_show/id_Xfirst.html"
        )
        val detail = NetworkCatalog.parseDetail(youku, NetworkVideo("youku:show", "Show", page.location()), page)
        assertEquals(40, detail.episodes.size)
        assertEquals("Show 40", detail.episodes.last().title)
        assertEquals("https://v.youku.com/v_show/id_Xvideo40.html", detail.episodes.last().pageUrl)
    }

    @Test fun youkuArchiveHydrationReadsFullShowListAndRejectsOtherCollections() {
        val showId = "aeda20ae9e4f46a7a785"
        val rows = org.json.JSONArray()
        repeat(50) { index ->
            val number = index + 1
            rows.put(org.json.JSONObject()
                .put("action_type", "JUMP_TO_VIDEO")
                .put("action_value", "Xepisode$number")
                .put("stage", number)
                .put("title", "第${number}集"))
        }
        rows.put(org.json.JSONObject()
            .put("action_type", "JUMP_TO_VIDEO")
            .put("action_value", "Xother")
            .put("stage", 1)
            .put("showId", "different-show")
            .put("title", "第1集"))
        rows.put(org.json.JSONObject().put("title", "更多"))
        val root = org.json.JSONObject()
            .put("pageMap", org.json.JSONObject().put("extra", org.json.JSONObject().put("showId", showId)))
            .put("moduleList", org.json.JSONArray().put(org.json.JSONObject().put("components", org.json.JSONArray().put(
                org.json.JSONObject().put("itemList", rows)
            ))))

        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(root, "少年包青天", showId, expectedCount = 50)

        assertEquals(50, episodes.size)
        assertEquals("https://v.youku.com/v_show/id_Xepisode50.html", episodes.last().pageUrl)
        assertEquals("https://list.youku.com/show/id_$showId.html", NetworkSiteSearchAdapters.youkuArchiveUrl(showId))
        assertEquals("", NetworkSiteSearchAdapters.youkuArchiveUrl("../other"))
        assertEquals("https://m.youku.com/alipay_video/id_$showId.html", NetworkSiteSearchAdapters.youkuMobileShowUrl(showId))
        assertEquals("", NetworkSiteSearchAdapters.youkuMobileShowUrl("../other"))
    }

    @Test fun youkuExpandedSeriesHydrationFiltersNavigationAndOtherShows() {
        val episodes = org.json.JSONArray()
        repeat(45) { index ->
            val number = index + 1
            episodes.put(org.json.JSONObject()
                .put("videoId", "Xepisode$number")
                .put("title", "少年包青天 第三部 ${"%02d".format(number)}")
                .put("displayName", number.toString())
                .put("payMark", if (number == 45) 1 else 0))
        }
        episodes.put(org.json.JSONObject().put("title", "更多").put("action", org.json.JSONObject().put("value", "youku://soku/series?...")))
        val sameNamedOtherShow = org.json.JSONObject().put("nodes", org.json.JSONArray().put(
            org.json.JSONObject().put("data", org.json.JSONObject().put("realShowId", "show-other"))
        ).put(org.json.JSONObject().put("nodes", org.json.JSONArray().put(
            org.json.JSONObject().put("videoId", "Xother").put("title", "少年包青天 第三部 99")
        ))))
        val selectedShow = org.json.JSONObject().put("nodes", org.json.JSONArray().put(
            org.json.JSONObject().put("data", org.json.JSONObject().put("realShowId", "show-third"))
        ).put(org.json.JSONObject().put("nodes", episodes)))
        val root = org.json.JSONObject().put("data", org.json.JSONObject().put("nodes", org.json.JSONArray().put(selectedShow).put(sameNamedOtherShow)))
        val result = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(root, "少年包青天 第三部", "show-third", expectedCount = 5)
        assertEquals(45, result.size)
        assertEquals("少年包青天 第三部 01", result.first().title)
        assertEquals("少年包青天 第三部 45", result.last().title)
        assertEquals("https://v.youku.com/v_show/id_Xepisode45.html", result.last().pageUrl)
        assertTrue(result.none { it.title == "更多" || it.title.endsWith("99") })
    }

    @Test fun youkuArchiveRowsUseNestedActionShowIdentityWhenPageMetadataOmitsIt() {
        val rows = org.json.JSONArray()
            .put(org.json.JSONObject().put("action_type", "JUMP_TO_VIDEO").put("action_value", "Xtarget")
                .put("title", "演唱会精彩现场").put("stage", 1)
                .put("action", org.json.JSONObject().put("extra", org.json.JSONObject().put("showId", "target-show"))))
            .put(org.json.JSONObject().put("action_type", "JUMP_TO_VIDEO").put("action_value", "Xother")
                .put("title", "相邻节目推荐").put("stage", 1)
                .put("action", org.json.JSONObject().put("extra", org.json.JSONObject().put("showId", "other-show"))))
        val root = org.json.JSONObject().put("moduleList", org.json.JSONArray().put(
            org.json.JSONObject().put("components", org.json.JSONArray().put(
                org.json.JSONObject().put("itemList", rows)
            ))
        ))

        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(root, "目标综艺", "target-show")

        assertEquals(1, episodes.size)
        assertEquals("https://v.youku.com/v_show/id_Xtarget.html", episodes.single().pageUrl)
        assertEquals("演唱会精彩现场", episodes.single().title)
    }

    @Test fun youkuEpisodeTitlesWithChineseEpisodeSuffixesAreKept() {
        val rows = org.json.JSONArray().put(org.json.JSONObject().put("videoId", "Xepisode01")
            .put("title", "Show \u7b2c1\u96c6").put("stage", 1).put("action_type", "JUMP_TO_VIDEO").put("action_value", "Xepisode01"))
        val root = org.json.JSONObject().put("moduleList", org.json.JSONArray().put(
            org.json.JSONObject().put("components", org.json.JSONArray().put(
                org.json.JSONObject().put("itemList", rows)
            ))
        ))
        val result = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(root, "Show")
        assertEquals(1, result.size)
        assertEquals("https://v.youku.com/v_show/id_Xepisode01.html", result.single().pageUrl)
    }

    @Test fun youkuSeasonAliasDoesNotHideEpisodesFromTheCanonicalSeriesTitle() {
        val row = org.json.JSONObject().put("action_value", "Xalias01").put("action_type", "JUMP_TO_VIDEO")
            .put("stage", 1).put("title", "\u7b2c1\u671f")
        val root = org.json.JSONObject().put("pageMap", org.json.JSONObject().put("extra", org.json.JSONObject().put("showId", "alias-show"))).put("moduleList", org.json.JSONArray().put(
            org.json.JSONObject().put("components", org.json.JSONArray().put(org.json.JSONObject().put("itemList", org.json.JSONArray().put(row))))
        ))
        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(
            root, "\u4e2d\u56fd\u65b0\u6b4c\u58f0 2016(\u522b\u540d:\u4e2d\u56fd\u597d\u58f0\u97f3 \u7b2c\u4e94\u5b63)", "alias-show"
        )
        assertEquals(1, episodes.size)
        assertEquals("https://v.youku.com/v_show/id_Xalias01.html", episodes.single().pageUrl)
    }

    @Test fun youkuInitialDataAssignmentIsParsedBeforeFollowingPageScripts() {
        val data = org.json.JSONObject().put("data", org.json.JSONObject().put("nodes", org.json.JSONArray().put(
            org.json.JSONObject().put("videoId", "Xone").put("title", "少年包青天 第三部 01")
        )))
        val source = "window.__INITIAL_DATA__ =$data;window.__ENV__ = \"prod\";window.keyword = \"少年包青天\";"
        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeScript(source, "少年包青天 第三部")
        assertEquals("https://v.youku.com/v_show/id_Xone.html", episodes.single().pageUrl)
    }

    @Test fun expansionLinksOnlyFollowNavigationToTheSameProvider() {
        val show = NetworkSite("fixture", "Fixture", "https://video.example/", "https://video.example/search?q={query}")
        val page = Jsoup.parse(
            "<a href='/episodes/all'>查看全部</a><a href='https://ads.example/more'>更多</a><a href='/watch/1'>第1集</a><a href='javascript:void(0)' onclick=\"open('/episodes/season2')\">展开</a>",
            "https://video.example/detail/show"
        )
        assertEquals(
            listOf("https://video.example/episodes/all", "https://video.example/episodes/season2"),
            NetworkCatalog.episodeExpansionUrls(show, page.location(), page)
        )
    }

    @Test fun officialPlaybackFallbackStaysOnSelectedProviderHost() {
        val iqiyi = NetworkSite("iqiyi", "iQIYI", "https://www.iqiyi.com/", "https://www.iqiyi.com/search?q={query}")
        assertTrue(NetworkCatalog.isOfficialSitePage(iqiyi, "https://www.iqiyi.com/v_episode.html"))
        assertFalse(NetworkCatalog.isOfficialSitePage(iqiyi, "https://malicious.example/watch"))
        assertFalse(NetworkCatalog.isOfficialSitePage(iqiyi, "http://www.iqiyi.com/v_episode.html"))
    }

    @Test fun playbackPageFallbackMustMatchSelectedProviderAndUseHttps() {
        val youku = NetworkSite("youku", "Youku", "https://youku.com/", "https://so.youku.com/search?q={query}")
        assertTrue(NetworkMediaResolver.isSelectedProviderPage(youku, "https://v.youku.com/v_show/id.html"))
        assertFalse(NetworkMediaResolver.isSelectedProviderPage(youku, "https://v.qq.com/x/cover/series.html"))
        assertFalse(NetworkMediaResolver.isSelectedProviderPage(youku, "http://v.youku.com/v_show/id.html"))
    }

    @Test fun crossProviderEpisodeUsesTheOfficialHostAdapterInsteadOfRejectingIt() {
        val youku = NetworkSites.defaults.first { it.id == "youku" }
        val tencentEpisode = NetworkEpisode(
            id = "tx-episode-1",
            title = "现在就出发 第1期",
            pageUrl = "https://v.qq.com/x/cover/mzc002001bk7moh/b4102vfzih2.html"
        )

        val result = NetworkMediaResolver.classifyResolution(youku, tencentEpisode, EpisodeMediaResolution())

        assertTrue(result is ResolvedMedia.NeedsScript)
        assertEquals(tencentEpisode.pageUrl, (result as ResolvedMedia.NeedsScript).pageUrl)
        assertEquals("tencent", NetworkCatalog.officialSiteForUrl(tencentEpisode.pageUrl)?.id)
    }

    private fun idToDisplayName(id: String) = when (id) {
        "iqiyi" -> "iQIYI"
        "tencent" -> "Tencent"
        "youku" -> "Youku"
        "mango" -> "Mango"
        else -> "Bilibili"
    }

    @Test fun officialSearchAdaptersKeepSeriesTitlesDetailsAndEpisodeCounts() {
        val youku = org.json.JSONObject("""{"pageComponentList":[{"commonData":{"showId":"show-1","episodeTotal":40,"feature":"40集全","titleDTO":{"displayName":"少年包青天"},"posterDTO":{"vThumbUrl":"https://img.example/poster.jpg"},"leftButtonDTO":{"action":{"value":"https://v.youku.com/v_show/id_Xshow123.html"}}}}]}""")
        val youkuResult = NetworkSiteSearchAdapters.parseYouku(youku).single()
        assertEquals("少年包青天", youkuResult.title)
        assertEquals("https://v.youku.com/v_show/id_Xshow123.html", youkuResult.url)
        assertEquals(40, youkuResult.episodeCount)

        val iqiyi = org.json.JSONObject("""{"data":{"docinfos":[{"albumDocInfo":{"albumTitle":"少年包青天Ⅲ","albumId":"1173","albumLink":"http://www.iqiyi.com/a_1.html","albumImg":"http://img.example/i.jpg","itemTotalNumber":45}}]}}""")
        val iqiyiResult = NetworkSiteSearchAdapters.parseIqiyi(iqiyi).single()
        assertEquals("少年包青天Ⅲ", iqiyiResult.title)
        assertEquals("https://www.iqiyi.com/a_1.html", iqiyiResult.url)
        assertEquals(45, iqiyiResult.episodeCount)

        val crossProviderIqiyi = JSONObject("""{"data":{"docinfos":[{"albumDocInfo":{"albumTitle":"中国新歌声","qipu_id":"210373714","albumLink":"https://v.qq.com/x/cover/npc04ond6jqnb64.html","itemTotalNumber":38}}]}}""")
        val crossProviderResult = NetworkSearchStrategy_Iqiyi.parseIqiyi(crossProviderIqiyi).single()
        assertEquals("tencent", crossProviderResult.siteId)
        assertEquals("iqiyi", crossProviderResult.searchSiteId)
        assertEquals("npc04ond6jqnb64", crossProviderResult.episodeCollectionId)
        assertEquals(38, crossProviderResult.episodeCount)

        val tencent = org.json.JSONObject("""{"data":{"normalList":{"itemList":[{"videoInfo":{"id":"vid-1","title":"少年包青天","subjectDoc":{"id":"cover-1","videoNum":40,"episodeSites":[{"episodeInfoList":[{"id":"ep-1","title":"Episode 1","url":"https://v.qq.com/x/cover/cover-1/ep-1.html"}]}]}}}]}}}""")
        val tencentResult = NetworkSiteSearchAdapters.parseTencent(tencent).single()
        assertEquals("少年包青天", tencentResult.title)
        assertTrue(tencentResult.url.startsWith("https://v.qq.com/"))
        assertEquals(40, tencentResult.episodeCount)
        assertEquals("https://v.qq.com/x/cover/cover-1/ep-1.html", tencentResult.episodes.single().pageUrl)

        val mango = org.json.JSONObject("""{"data":{"contents":[{"type":"video","data":[{"id":"m1","title":"少年包青天","url":"https://www.mgtv.com/b/1.html","videoCount":40}]}]}}""")
        val mangoResult = NetworkSiteSearchAdapters.parseMango(mango).single()
        assertEquals("少年包青天", mangoResult.title)
        assertEquals(40, mangoResult.episodeCount)

        val federatedMango = JSONObject("""{"data":{"contents":[{"type":"video","data":[{"id":"cross-1","title":"中国新歌声 2016","url":"https://v.qq.com/x/cover/npc04ond6jqnb64.html","videoCount":38}]}]}}""")
        val federatedMangoResult = NetworkSearchStrategy_Mango.parseMango(federatedMango).single()
        assertEquals("tencent", federatedMangoResult.siteId)
        assertEquals("mango", federatedMangoResult.searchSiteId)
        assertEquals("npc04ond6jqnb64", federatedMangoResult.episodeCollectionId)

        val bili = org.json.JSONObject("""{"data":{"result":[{"result_type":"video","data":[{"bvid":"BV1abc","title":"《<em class=keyword>少年包青天</em>》共40集","arcurl":"http://www.bilibili.com/video/BV1abc","pic":"//i.example/a.jpg"}]}]}}""")
        val biliResult = NetworkSiteSearchAdapters.parseBilibili(bili).single()
        assertEquals("《少年包青天》共40集", biliResult.title)
        assertEquals("https://www.bilibili.com/video/BV1abc", biliResult.url)
        assertEquals("Count-like text in a video title must not fabricate 40 episode links", 0, biliResult.episodeCount)
    }

    @Test fun youkuFederatedCardsKeepTheActualMangoPlaybackProvider() {
        val payload = org.json.JSONObject("""{"pageComponentList":[{"commonData":{"showId":"series-1","episodeTotal":12,"titleDTO":{"displayName":"我是歌手 第二季"},"leftButtonDTO":{"action":{"value":"https://www.mgtv.com/b/44819/1107959.html"}}}}]}""")

        val result = NetworkSiteSearchAdapters.parseYouku(payload).single()
        assertEquals("mango", result.siteId)
        assertEquals("youku", result.searchSiteId)
        assertEquals("https://www.mgtv.com/b/44819/1107959.html", result.url)
        assertEquals(12, result.episodeCount)
        assertEquals("44819", result.episodeCollectionId)
    }

    @Test fun youkuFederatedIqiyiCardDoesNotReuseYoukuCollectionId() {
        val payload = JSONObject("""{"pageComponentList":[{"commonData":{"showId":"youku-series-1","realShowId":"youku-series-1","episodeTotal":15,"titleDTO":{"displayName":"中国好声音 2016"},"leftButtonDTO":{"action":{"value":"https://www.iqiyi.com/v_19n8eoknm48.html"}}}}]}""")

        val result = NetworkSiteSearchAdapters.parseYouku(payload).single()

        assertEquals("iqiyi", result.siteId)
        assertEquals("youku", result.searchSiteId)
        assertEquals("", result.episodeCollectionId)
        assertEquals("https://www.iqiyi.com/v_19n8eoknm48.html", result.url)
    }

    @Test fun crossProviderResultRemainsPlayableWhenTargetHasNoEpisodeCollection() {
        val site = NetworkSites.defaults.first { it.id == "iqiyi" }
        val crossProviderVideo = NetworkVideo(
            id = "iqiyi:episode-1", title = "中国好声音 2016", url = "https://www.iqiyi.com/v_19n8eoknm48.html",
            siteId = "iqiyi", searchSiteId = "youku", episodeCount = 15
        )

        val episodes = NetworkCatalog.ensureSelectableEpisodes(site, crossProviderVideo, emptyList())

        assertEquals(1, episodes.size)
        assertEquals(crossProviderVideo.url, episodes.single().pageUrl)
        assertEquals(crossProviderVideo.title, episodes.single().title)
    }

    @Test fun redirectedEpisodeUsesTheActualOfficialProviderForResolution() {
        val youku = NetworkSites.defaults.first { it.id == "youku" }
        val episode = NetworkEpisode("ep-1", "第1集", "https://v.youku.com/v_show/id_example.html")
        val redirectedUrl = "https://v.qq.com/x/cover/series/episode.html"

        val (provider, redirectedEpisode) = NetworkCatalog.playbackProviderPageContext(youku, episode, redirectedUrl)

        assertEquals("tencent", provider.id)
        assertEquals(redirectedUrl, redirectedEpisode.pageUrl)
        assertEquals(episode.title, redirectedEpisode.title)
    }

    @Test fun crossProviderSeriesMatchesByItsExactOfficialEpisodeUrl() {
        val site = NetworkSites.defaults.first { it.id == "iqiyi" }
        val targetUrl = "https://www.iqiyi.com/v_19n8eoknm48.html"
        val source = NetworkVideo(
            id = "iqiyi:series", title = "中国新歌声 2016（别名：中国好声音第五季）", url = targetUrl,
            siteId = "iqiyi", searchSiteId = "youku", episodeCount = 15
        )
        val matching = NetworkVideo(
            id = "iqiyi:album", title = "中国新歌声 2016", url = "https://www.iqiyi.com/a_album-2016.html",
            siteId = "iqiyi", episodeCount = 15, episodeCollectionId = "album-2016",
            episodes = listOf(NetworkEpisode("episode", "第1期", targetUrl))
        )
        val unrelated = matching.copy(
            id = "iqiyi:other", title = "中国好声音 2021", episodeCollectionId = "album-2021",
            episodes = listOf(NetworkEpisode("other", "第1期", "https://www.iqiyi.com/v_other.html"))
        )

        assertEquals(matching, NetworkCatalog.matchCrossProviderSeries(site, source, listOf(unrelated, matching)))
    }

    @Test fun crossProviderTencentSeriesMatchesTheTargetCoverId() {
        val site = NetworkSites.defaults.first { it.id == "tencent" }
        val source = NetworkVideo(
            id = "tencent:episode", title = "中国好声音 2019", url = "https://v.qq.com/x/cover/cover-2019/episode.html",
            siteId = "tencent", searchSiteId = "youku", episodeCount = 15
        )
        val matching = NetworkVideo(
            id = "tencent:series", title = "中国好声音", url = "https://v.qq.com/x/cover/cover-2019.html",
            siteId = "tencent", episodeCollectionId = "cover-2019"
        )
        val unrelated = matching.copy(id = "tencent:other", episodeCollectionId = "cover-2021")

        assertEquals(matching, NetworkCatalog.matchCrossProviderSeries(site, source, listOf(unrelated, matching)))
    }

    @Test fun iqiyiFederatedSearchCanMatchASeasonHostedByTencent() {
        val iqiyi = NetworkSites.defaults.first { it.id == "iqiyi" }
        val source = NetworkVideo(
            id = "iqiyi:episode", title = "中国新歌声 2016（别名：中国好声音 第五季）",
            url = "https://www.iqiyi.com/v_19n8eoknm48.html", siteId = "iqiyi", searchSiteId = "youku"
        )
        val tencentSeason = NetworkVideo(
            id = "iqiyi:210373714", title = "中国新歌声",
            url = "https://v.qq.com/x/cover/npc04ond6jqnb64.html",
            siteId = "tencent", searchSiteId = "iqiyi", episodeCollectionId = "npc04ond6jqnb64", episodeCount = 38
        )

        assertEquals(
            tencentSeason,
            NetworkCatalog.matchCrossProviderSeries(iqiyi, source, listOf(tencentSeason), "中国新歌声 2016")
        )

        val unrelatedCartoon = tencentSeason.copy(title = "中国好声音动画版", episodeCollectionId = "cartoon")
        assertEquals(
            null,
            NetworkCatalog.matchCrossProviderSeries(iqiyi, source, listOf(unrelatedCartoon), "中国好声音 第五季")
        )
    }

    @Test fun iqiyiFederatedSearchPrefersItsOwnMatchingSeasonBeforeHandoff() {
        val iqiyi = NetworkSites.defaults.first { it.id == "iqiyi" }
        val source = NetworkVideo(
            id = "iqiyi:episode", title = "中国新歌声 2016（别名：中国好声音 第五季）",
            url = "https://www.iqiyi.com/v_19n8eoknm48.html", siteId = "iqiyi", searchSiteId = "youku"
        )
        val ownSeason = NetworkVideo(
            id = "iqiyi:season", title = "中国新歌声 2016",
            url = "https://www.iqiyi.com/a_album-2016.html", siteId = "iqiyi", episodeCount = 15
        )
        val federatedSeason = NetworkVideo(
            id = "tencent:season", title = "中国新歌声",
            url = "https://v.qq.com/x/cover/npc04ond6jqnb64.html", siteId = "tencent",
            searchSiteId = "iqiyi", episodeCollectionId = "npc04ond6jqnb64", episodeCount = 38
        )

        assertEquals(
            ownSeason,
            NetworkCatalog.matchCrossProviderSeries(iqiyi, source, listOf(federatedSeason, ownSeason), "中国新歌声 2016")
        )
    }

    @Test fun iqiyiEpisodePageCanRevealItsOwningAlbumId() {
        val html = """<script>window.__INITIAL_DATA__={"tvId":"episode-1","qipuId":"album-2016","albumId":"album-2016"}</script>"""

        assertEquals("album-2016", NetworkSearchStrategy_Iqiyi.iqiyiAlbumIdFromEpisodeHtml(html, "episode-1"))
    }

    @Test fun tencentEpisodesAreReadFromTheOfficialCoverDocument() {
        val episodes = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", "ep-1").put("title", "1").put("url", "https://v.qq.com/x/cover/series/ep-1.html"))
            .put(org.json.JSONObject().put("id", "ep-2").put("title", "2").put("url", "https://v.qq.com/x/cover/series/ep-2.html"))
        val videoInfo = org.json.JSONObject()
            .put("title", "少年包青天")
            .put("subjectDoc", org.json.JSONObject().put("videoNum", 2))
            .put("coverDoc", org.json.JSONObject().put("episodeSites", org.json.JSONArray().put(
                org.json.JSONObject().put("episodeInfoList", episodes)
            )))
        val itemList = org.json.JSONArray().put(org.json.JSONObject().put("videoInfo", videoInfo))
        val payload = org.json.JSONObject().put("data", org.json.JSONObject()
            .put("normalList", org.json.JSONObject().put("itemList", itemList)))

        val video = NetworkSiteSearchAdapters.parseTencent(payload).single()

        assertEquals(2, video.episodes.size)
        assertEquals(listOf("1", "2"), video.episodes.map { it.title })
    }

    @Test fun tencentPublicDetailCardsReturnOnlyEpisodesFromTheSelectedCollection() {
        fun card(cid: String, vid: String, title: String) = org.json.JSONObject()
            .put("type", "pc_web_episode_list")
            .put("params", org.json.JSONObject().put("cid", cid).put("vid", vid).put("title", title))
        val episodeCards = org.json.JSONObject()
            .put("0", org.json.JSONObject().put("cards", org.json.JSONArray().put(card("series-1", "video001", "1"))))
            .put("1", org.json.JSONObject().put("cards", org.json.JSONArray().put(card("series-1", "video002", "2"))))
            .put("2", org.json.JSONObject().put("cards", org.json.JSONArray().put(card("neighbor-series", "video003", "3"))))
        val payload = org.json.JSONObject().put("ret", 0).put("data", org.json.JSONObject().put(
            "CardList", org.json.JSONArray().put(org.json.JSONObject()
                .put("type", "pc_web_episode_list")
                .put("children_list", episodeCards))
        ))

        val episodes = NetworkSiteSearchAdapters.parseTencentDetailEpisodes(payload, "series-1")

        assertEquals(listOf("1", "2"), episodes.map { it.title })
        assertEquals(listOf(
            "https://v.qq.com/x/cover/series-1/video001.html",
            "https://v.qq.com/x/cover/series-1/video002.html"
        ), episodes.map { it.pageUrl })
    }

    @Test fun tencentEpisodeTabsExposeOnlyAdditionalPagesForTheSelectedCollection() {
        val tabs = org.json.JSONArray()
            .put(org.json.JSONObject().put("page_context", "cid=series-1&episode_begin=1&episode_end=30"))
            .put(org.json.JSONObject().put("page_context", "cid=series-1&episode_begin=31&episode_end=45&req_from=web_vsite&siteName=%E5%AE%98%E7%BD%91"))
            .put(org.json.JSONObject().put("page_context", "cid=neighbor-series&episode_begin=31&episode_end=45"))
        val payload = org.json.JSONObject().put("ret", 0).put("data", org.json.JSONObject().put(
            "CardList", org.json.JSONArray().put(org.json.JSONObject()
                .put("type", "pc_web_episode_list")
                .put("params", org.json.JSONObject().put("tabs", tabs.toString())))
        ))

        val pages = NetworkSearchStrategy_Tencent.tencentEpisodeTabPageParams(payload, "series-1")

        assertEquals(1, pages.size)
        assertEquals(31, pages.single().optInt("episode_begin"))
        assertEquals(45, pages.single().optInt("episode_end"))
        assertEquals("web_vsite", pages.single().optString("req_from"))
        assertEquals("官网", pages.single().optString("siteName"))
    }

    @Test fun tencentSelectedSeasonContextLoadsTheMainEpisodeCollection() {
        val selectedSeason = "cid=series-1&detail_page_type=1&lid=season-4&req_from=web_vsite&req_from_second_type=detail_operation"
        val bonusCategory = "chapter_name=花絮&cid=series-1&detail_page_type=1&lid=season-4&req_from=web_vsite&req_from_second_type=change_section"
        val cards = org.json.JSONObject()
            .put("0", org.json.JSONObject().put("cards", org.json.JSONArray().put(
                org.json.JSONObject().put("params", org.json.JSONObject().put("title", "第4季").put("page_context", selectedSeason))
            )))
            .put("1", org.json.JSONObject().put("cards", org.json.JSONArray().put(
                org.json.JSONObject().put("params", org.json.JSONObject().put("title", "花絮").put("page_context", bonusCategory))
            )))
        val payload = org.json.JSONObject().put("ret", 0).put("data", org.json.JSONObject().put(
            "CardList", org.json.JSONArray().put(org.json.JSONObject()
                .put("type", "pc_web_episode_list")
                .put("children_list", cards))
        ))

        val pages = NetworkSearchStrategy_Tencent.tencentEpisodeTabPageParams(payload, "series-1")

        assertEquals(1, pages.size)
        assertEquals("series-1", pages.single().optString("cid"))
        assertEquals("season-4", pages.single().optString("lid"))
        assertFalse(pages.single().has("chapter_name"))
    }

    @Test fun tencentChapterLabeledMainTabIsKeptButBonusPagesAreDropped() {
        val mainChapter = "chapter_name=正片&cid=series-1&detail_page_type=1&lid=season-4&req_from=web_vsite&req_from_second_type=detail_operation"
        val bonusPaged = "chapter_name=花絮&cid=series-1&episode_begin=31&episode_end=45&req_from=web_vsite"
        val cards = org.json.JSONObject()
            .put("0", org.json.JSONObject().put("cards", org.json.JSONArray().put(
                org.json.JSONObject().put("params", org.json.JSONObject().put("title", "第4季").put("page_context", mainChapter))
            )))
            .put("1", org.json.JSONObject().put("cards", org.json.JSONArray().put(
                org.json.JSONObject().put("params", org.json.JSONObject().put("title", "花絮").put("page_context", bonusPaged))
            )))
        val payload = org.json.JSONObject().put("ret", 0).put("data", org.json.JSONObject().put(
            "CardList", org.json.JSONArray().put(org.json.JSONObject()
                .put("type", "pc_web_episode_list")
                .put("children_list", cards))
        ))

        val pages = NetworkSearchStrategy_Tencent.tencentEpisodeTabPageParams(payload, "series-1")

        assertEquals(1, pages.size)
        assertEquals("正片", pages.single().optString("chapter_name"))
        assertEquals("season-4", pages.single().optString("lid"))
    }

    @Test fun mangoInitialStateReturnsEveryEpisodePage() {
        val rows = org.json.JSONArray()
            .put(org.json.JSONObject().put("partId", "episode-1").put("clipId", "show-1").put("videoIndex", 1).put("title", "Episode 1").put("chargeType", "1"))
            .put(org.json.JSONObject().put("partId", "episode-2").put("clipId", "show-1").put("videoIndex", 2).put("title", "Episode 2").put("chargeType", "0"))
        val state = org.json.JSONObject().put("playPage", org.json.JSONObject().put("clipList", org.json.JSONObject().put("total", 2).put("list", rows)))
        val page = Jsoup.parse("<script>window.__INITIAL_STATE__=$state;</script>", "https://www.mgtv.com/b/show-1/episode-1.html")
        val mango = NetworkSite("mango", "Mango", "https://www.mgtv.com/", "https://so.mgtv.com/so?k={query}")
        val detail = NetworkCatalog.parseDetail(mango, NetworkVideo("show", "Show", page.location()), page)
        assertEquals(2, detail.episodes.size)
        assertEquals("https://www.mgtv.com/b/show-1/episode-1.html", detail.episodes.first().pageUrl)
    }

    @Test fun mangoSearchResultKeepsSeriesIdAndPublicEpisodeLinks() {
        val search = org.json.JSONObject("""{"data":{"contents":[{"data":[{"id":"clip-1","title":"Show","url":"https://www.mgtv.com/b/104622/1093740.html","videoCount":12}]}]}}""")
        val video = NetworkSiteSearchAdapters.parseMango(search).single()
        assertEquals("104622", video.episodeCollectionId)

        val response = org.json.JSONObject("""{"code":0,"data":{"tabs":[{"tabId":"104622","name":"Season 3","current":1}],"page":{"total":2,"pageTotal":1},"list":[{"clipId":"104622","videoId":"1077473","serialno":"2","title":"Episode 2","vipMark":0},{"clipId":"104622","videoId":"1089952","serialno":"4","detailTitle":{"title":"Episode 4"},"vipMark":0},{"clipId":"other-season","videoId":"other-1","title":"Other Season"}]}}""")
        val episodes = NetworkSiteSearchAdapters.parseMangoEpisodeList(response, "104622")
        assertEquals(2, episodes.size)
        assertEquals("https://www.mgtv.com/b/104622/1077473.html", episodes[0].pageUrl)
    }

    @Test fun mangoSearchReadsFlatListItemsWhenGroupedContentsAreEmpty() {
        val payload = org.json.JSONObject(
            """{"data":{"listItems":[{"id":"clip-1","title":"少年包青天","url":"https://www.mgtv.com/b/104622/1093740.html","videoCount":12}],"contents":[]}}"""
        )

        val result = NetworkSiteSearchAdapters.parseMango(payload).single()

        assertEquals("少年包青天", result.title)
        assertEquals("mango", result.siteId)
        assertEquals("104622", result.episodeCollectionId)
        assertEquals(12, result.episodeCount)
    }

    @Test fun mangoSeasonTitlesCanHydrateWhenSearchOmitsEpisodeCount() {
        assertTrue(NetworkSearchStrategy_Mango.isSeasonCollectionCandidate("我是歌手第四季"))
        assertTrue(NetworkSearchStrategy_Mango.isSeasonCollectionCandidate("中国好声音 2021"))
        assertFalse(NetworkSearchStrategy_Mango.isSeasonCollectionCandidate("2016 我是歌手第四季双年巅峰会 VIP"))
        assertFalse(NetworkSearchStrategy_Mango.isSeasonCollectionCandidate("李荣浩加盟中国好声音"))
        assertEquals(
            "290525" to "290525",
            NetworkSearchStrategy_Mango.mangoEpisodeRequestIds("https://www.mgtv.com/b/290525.html", "")
        )
        assertEquals(
            "290525" to "3116640",
            NetworkSearchStrategy_Mango.mangoEpisodeRequestIds("https://www.mgtv.com/b/290525/3116640.html", "")
        )
    }

    @Test fun mangoStandaloneSearchResultDoesNotAdoptRelatedClipsAsEpisodes() {
        val site = NetworkSites.defaults.single { it.id == "mango" }
        val video = NetworkVideo(
            id = "mango:5786326",
            title = "李荣浩加盟中国好声音",
            url = "https://www.mgtv.com/b/328433/5786326.html",
            siteId = "mango",
            episodeCollectionId = "328433"
        )

        val detail = NetworkCatalog.fetchDetail(site, video)

        assertEquals(listOf(video.url), detail.episodes.map { it.pageUrl })
        assertEquals(listOf(video.title), detail.episodes.map { it.title })
    }

    @Test fun selectedSearchSiteDoesNotReplaceActualProviderOnResultNavigation() {
        val mango = NetworkSites.defaults.single { it.id == "mango" }
        val tencentResult = NetworkVideo(
            id = "tencent:season",
            title = "中国好声音 2022",
            url = "https://v.qq.com/x/cover/season.html",
            siteId = "tencent",
            searchSiteId = "youku"
        )
        val cloudResult = tencentResult.copy(siteId = "wsyzy", searchSiteId = "mango")

        assertEquals("tencent", detailProviderSiteId(mango, tencentResult))
        assertEquals("wsyzy", detailProviderSiteId(mango, cloudResult))
    }

    @Test fun mangoRelatedClipFeedWithoutMatchingSeasonTabsIsNotEpisodeList() {
        val feed = JSONObject("""{"data":{"page":{"total":321,"pageTotal":6},"list":[{"clipId":"329630","videoId":"5658381","serialno":"24","title":"容乐吃下销魂散瞬间白头","type":4}]}}""")

        assertTrue(NetworkSiteSearchAdapters.parseMangoEpisodeList(feed, "329630").isEmpty())
    }

    @Test fun bilibiliMultipartViewMetadataReturnsEveryPartLink() {
        val response = org.json.JSONObject("""{"code":0,"data":{"bvid":"BV1xx411c7mD","pages":[{"cid":101,"page":1,"part":"Episode 1"},{"cid":102,"page":2,"part":"Episode 2"}]}}""")
        val episodes = NetworkSiteSearchAdapters.parseBilibiliEpisodes(response)
        assertEquals(2, episodes.size)
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD/?p=2", episodes.last().pageUrl)
    }

    @Test fun bilibiliDetailMergeDropsLiveRecordingChunksButKeepsRealEpisodes() {
        val episodes = listOf(
            NetworkEpisode("chunk", "20261031-201334-少年包青天！！-002-00.04.00.000-00.06.00.000", "https://www.bilibili.com/video/BVchunk"),
            NetworkEpisode("episode", "少年包青天 第1集", "https://www.bilibili.com/video/BVepisode")
        )

        assertEquals(listOf("episode"), NetworkCatalog.filterBilibiliTransportEpisodes(episodes).map { it.id })
    }

    @Test fun bilibiliRecordingChunksAreNotExposedAsSeriesEpisodes() {
        val chunks = org.json.JSONArray()
            .put(org.json.JSONObject().put("cid", 101).put("page", 1)
                .put("part", "20261031-201334-少年包青天！！-002-00.04.00.000-00.06.00.000"))
            .put(org.json.JSONObject().put("cid", 102).put("page", 2)
                .put("part", "20261031-201334-少年包青天！！-002-00.06.00.000-00.08.00.000"))
        val payload = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("bvid", "BV1xx411c7mD").put("pages", chunks))

        assertTrue(NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload).isEmpty())
        assertTrue(NetworkSiteSearchAdapters.isBilibiliTransportChunkTitle(chunks.optJSONObject(0)!!.optString("part")))
        assertFalse(NetworkSiteSearchAdapters.isBilibiliTransportChunkTitle("少年包青天 第1集"))

        val search = org.json.JSONObject().put("data", org.json.JSONObject().put("result", org.json.JSONArray().put(
            org.json.JSONObject().put("result_type", "video").put("data", org.json.JSONArray().put(
                org.json.JSONObject().put("bvid", "BV1xx411c7mD").put("title", "少年包青天！！")
                    .put("videos", 2).put("pages", chunks)
            ))
        )))
        val video = NetworkSiteSearchAdapters.parseBilibili(search).single()
        assertEquals(0, video.episodeCount)
        assertTrue(video.episodes.isEmpty())
    }

    @Test fun bilibiliGroupedEpisodeRangesExpandIntoOneExactLinkPerEpisode() {
        val groups = listOf(
            NetworkEpisode("range-1", "少年包青天 1-5", "https://www.bilibili.com/video/BVrange00001"),
            NetworkEpisode("range-2", "少年包青天 6-10", "https://www.bilibili.com/video/BVrange00002"),
            NetworkEpisode("range-3", "少年包青天 11-40", "https://www.bilibili.com/video/BVrange00003")
        )
        val expanded = NetworkSiteSearchAdapters.expandBilibiliEpisodeRanges(groups, 40) { bvid ->
            val groupIndex = bvid.last().digitToInt()
            val size = listOf(5, 5, 30)[groupIndex - 1]
            val pages = org.json.JSONArray()
            for (number in 1..size) pages.put(org.json.JSONObject()
                .put("cid", groupIndex * 100 + number).put("page", number).put("part", "P$number"))
            org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject().put("bvid", bvid).put("pages", pages))
        }

        assertEquals(40, expanded.size)
        assertEquals((1..40).toList(), expanded.mapNotNull { NetworkSiteSearchAdapters.episodeNumber(it.title) })
        assertEquals(40, expanded.map { it.pageUrl }.distinct().size)
        assertTrue(expanded.all { it.title.isNotBlank() && it.pageUrl.contains("?p=") })
    }

    @Test fun bilibiliGroupedRangeExpandsAlongsideAlreadyIndividualEpisodes() {
        val rows = listOf(
            NetworkEpisode("range", "少年包青天 1-2", "https://www.bilibili.com/video/BVrange00001"),
            NetworkEpisode("e3", "第3集", "https://www.bilibili.com/bangumi/play/ep103"),
            NetworkEpisode("e4", "第4集", "https://www.bilibili.com/bangumi/play/ep104"),
            NetworkEpisode("e5", "第5集", "https://www.bilibili.com/bangumi/play/ep105")
        )
        val expanded = NetworkSiteSearchAdapters.expandBilibiliEpisodeRanges(rows, 5) {
            val pages = org.json.JSONArray().put(org.json.JSONObject().put("page", 1).put("part", "P1"))
                .put(org.json.JSONObject().put("page", 2).put("part", "P2"))
            org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject().put("bvid", "BVrange00001").put("pages", pages))
        }
        assertEquals(5, expanded.size)
        assertEquals((1..5).toList(), expanded.mapNotNull { NetworkSiteSearchAdapters.episodeNumber(it.title) }.sorted())
        assertEquals(5, expanded.map { it.pageUrl }.distinct().size)
    }

    @Test fun bilibiliGroupedRangesRemainGroupedWhenOfficialPagesDoNotMatchRange() {
        val groups = listOf(
            NetworkEpisode("range-1", "少年包青天 1-5", "https://www.bilibili.com/video/BVrange00001"),
            NetworkEpisode("range-2", "少年包青天 6-10", "https://www.bilibili.com/video/BVrange00002"),
            NetworkEpisode("range-3", "少年包青天 11-40", "https://www.bilibili.com/video/BVrange00003")
        )
        var requests = 0
        val returned = NetworkSiteSearchAdapters.expandBilibiliEpisodeRanges(groups, 40) { bvid ->
            requests++
            val pages = org.json.JSONArray()
            val count = if (bvid.endsWith("3")) 29 else 5
            for (number in 1..count) pages.put(org.json.JSONObject().put("page", number).put("part", "P$number"))
            org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject().put("bvid", bvid).put("pages", pages))
        }

        assertEquals(groups, returned)
        assertEquals(3, requests)
    }

    @Test fun bilibiliEpisodeIdIsNotMistakenForItsOrdinalWhenResolvingTheSelectedEpisode() {
        assertEquals(40, NetworkCloudLibrary.currentEpisodeNumber(
            "https://www.bilibili.com/bangumi/play/ep123456789",
            "少年包青天第40集"
        ))
        assertEquals(6, NetworkCloudLibrary.currentEpisodeNumber(
            "https://www.bilibili.com/video/BV1example/?p=6",
            "少年包青天第6集"
        ))
    }

    @Test fun bilibiliLegacyAvViewFallsBackToPublicAndroidMetadataShape() {
        val urls = NetworkSiteSearchAdapters.bilibiliViewRequestUrls(null, "117369326274203")
        assertEquals(3, urls.size)
        assertTrue(urls[0].contains("/x/web-interface/view?aid="))
        assertTrue(urls[1].contains("/x/web-interface/view/detail?aid="))
        assertTrue(urls[2].contains("/x/v2/view?aid=") && urls[2].contains("mobi_app=android"))

        val pages = org.json.JSONArray()
            .put(org.json.JSONObject().put("cid", 501).put("page", 1).put("part", "Episode 1"))
            .put(org.json.JSONObject().put("cid", 502).put("page", 2).put("part", "Episode 2"))
        val wrapped = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("View", org.json.JSONObject().put("bvid", "BV1legacy12345").put("pages", pages)))
        val parsed = NetworkSiteSearchAdapters.parseBilibiliEpisodes(wrapped)
        assertEquals(2, parsed.size)
        assertEquals("https://www.bilibili.com/video/BV1legacy12345/?p=2", parsed.last().pageUrl)
    }

    @Test fun bilibiliSeasonSearchPreviewHydratesAllFortyEpisodesFromPublicSeasonData() {
        val preview = org.json.JSONArray()
        for (number in 1..5) preview.put(org.json.JSONObject()
            .put("id", 9000 + number).put("title", "少年包青天第${number}集")
            .put("url", "https://www.bilibili.com/bangumi/play/ep${9000 + number}"))
        val search = org.json.JSONObject().put("data", org.json.JSONObject().put("result", org.json.JSONArray().put(
            org.json.JSONObject().put("result_type", "media_bangumi").put("data", org.json.JSONArray().put(
                org.json.JSONObject().put("season_id", 12345).put("title", "少年包青天").put("url", "https://www.bilibili.com/bangumi/play/ss12345")
                    .put("episode_count", 40).put("eps", preview)
            ))
        )))
        val video = NetworkSiteSearchAdapters.parseBilibili(search).single()
        assertEquals(40, video.episodeCount)
        assertEquals("12345", video.episodeCollectionId)
        assertEquals(5, video.episodes.size) // Search is a preview; detail hydration must replace it with the full season.

        val allEpisodes = org.json.JSONArray()
        for (number in 1..40) allEpisodes.put(org.json.JSONObject()
            .put("id", 9000 + number).put("cid", 100_000 + number).put("bvid", "BVepisode$number")
            .put("title", "少年包青天第${number}集").put("long_title", "第${number}集"))
        val season = org.json.JSONObject().put("code", 0).put("result", org.json.JSONObject()
            .put("season_id", "12345").put("episodes", allEpisodes))
        val hydrated = NetworkSiteSearchAdapters.parseBilibiliEpisodes(season)
        assertEquals(40, hydrated.size)
        assertEquals(
            "https://www.bilibili.com/bangumi/play/ep9040?bvid=BVepisode40&cid=100040",
            hydrated.last().pageUrl
        )
        assertEquals("第40集", hydrated.last().title)
    }

    @Test fun bilibiliHydrationCombinesPreviewAndCompletePublicEndpointLists() {
        val preview = (1..5).map { number ->
            NetworkEpisode("preview-$number", "第${number}集", "https://www.bilibili.com/bangumi/play/ep$number")
        }
        val full = (1..40).map { number ->
            NetworkEpisode("full-$number", "第${number}集", "https://www.bilibili.com/bangumi/play/ep$number")
        }

        val merged = NetworkSiteSearchAdapters.mergeBilibiliEpisodeLists(listOf(preview, full))

        assertEquals(40, merged.size)
        assertEquals("https://www.bilibili.com/bangumi/play/ep40", merged.last().pageUrl)
        assertEquals("第1集", merged.first().title)
    }

    @Test fun bilibiliSearchReadsNestedMediaSeasonMetadataAndFiltersNavigationRows() {
        val preview = org.json.JSONArray()
            .put(org.json.JSONObject().put("ep_id", 71001).put("index_title", "第1集").put("long_title", "少年包青天 第一集"))
            .put(org.json.JSONObject().put("ep_id", 71002).put("index_title", "第2集").put("long_title", "少年包青天 第二集").put("badge", "大会员"))
            .put(org.json.JSONObject().put("title", "更多"))
        val search = org.json.JSONObject().put("data", org.json.JSONObject().put("result", org.json.JSONArray().put(
            org.json.JSONObject().put("result_type", "media_bangumi").put("data", org.json.JSONArray().put(
                org.json.JSONObject().put("media", org.json.JSONObject()
                    .put("season_id", 778899).put("title", "少年包青天")
                    .put("link", "https://www.bilibili.com/bangumi/play/ss778899")
                    .put("episode_count", 40).put("eps", preview))
            ))
        )))

        val video = NetworkSiteSearchAdapters.parseBilibili(search).single()
        assertEquals("少年包青天", video.title)
        assertEquals("778899", video.episodeCollectionId)
        assertEquals(40, video.episodeCount)
        assertEquals(2, video.episodes.size)
        assertEquals("https://www.bilibili.com/bangumi/play/ep71001", video.episodes[0].pageUrl)
    }

    @Test fun bilibiliEpisodeCollectionFiltersNavigationLabelsWithoutDroppingEpisodes() {
        val rows = org.json.JSONArray()
            .put(org.json.JSONObject().put("ep_id", 81001).put("index_title", "第1集").put("long_title", "少年包青天 第一集"))
            .put(org.json.JSONObject().put("ep_id", 81002).put("index_title", "第2集").put("long_title", "少年包青天 第二集"))
            .put(org.json.JSONObject().put("title", "更多"))
            .put(org.json.JSONObject().put("title", "展开全部"))
            .put(org.json.JSONObject().put("title", "查看全部"))
            .put(org.json.JSONObject().put("title", "下一页"))
        val parsed = NetworkSiteSearchAdapters.parseBilibiliSearchEpisodes(org.json.JSONObject().put("episodes", rows))
        assertEquals(listOf("第1集", "第2集"), parsed.map { it.title })
        assertEquals(2, parsed.map { it.pageUrl }.distinct().size)
    }

    @Test fun bilibiliMediaSearchEndpointReturnsSeasonAndPreviewEpisodeMetadata() {
        val payload = org.json.JSONObject("""{"code":0,"data":{"result":[{"title":"\u5c11\u5e74\u5305\u9752\u5929","season_id":778899,"media_id":123456,"link":"https://www.bilibili.com/bangumi/play/ss778899","index_show":"40\u96c6\u5168","eps":[{"id":71001,"index_title":"\u7b2c1\u96c6","badge":"\u5927\u4f1a\u5458"}]}]}}""")
        val video = NetworkSiteSearchAdapters.parseBilibiliMediaSearch(payload).single()
        assertEquals("\u5c11\u5e74\u5305\u9752\u5929", video.title)
        assertEquals("https://www.bilibili.com/bangumi/play/ss778899", video.url)
        assertEquals("778899", video.episodeCollectionId)
        assertEquals(40, video.episodeCount)
        assertEquals("https://www.bilibili.com/bangumi/play/ep71001", video.episodes.single().pageUrl)
    }

    @Test fun bilibiliAvCollectionExpandsAllPagesUsingTheResolvedBvid() {
        val pages = org.json.JSONArray()
        repeat(40) { index ->
            pages.put(org.json.JSONObject().put("cid", 90000 + index).put("page", index + 1).put("part", "第${index + 1}集"))
        }
        val payload = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("bvid", "BV1test123456").put("pages", pages))

        val episodes = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)

        assertEquals(40, episodes.size)
        assertEquals(40, episodes.map { it.pageUrl }.distinct().size)
        assertEquals("https://www.bilibili.com/video/BV1test123456/?p=40", episodes.last().pageUrl)
    }

    @Test fun bilibiliUgcSeasonExpandsEveryNestedEpisodeAndBuildsPublicLinks() {
        val episodes = org.json.JSONArray()
        repeat(40) { index ->
            episodes.put(org.json.JSONObject().put("arc", org.json.JSONObject()
                .put("aid", 80000 + index).put("bvid", "BV1page${index.toString().padStart(4, '0')}X")
                .put("title", "少年包青天 第${index + 1}集")))
        }
        val payload = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("bvid", "BV1root123456").put("pages", org.json.JSONArray().put(
                org.json.JSONObject().put("cid", 1).put("page", 1).put("part", "合集入口")
            )).put("ugc_season", org.json.JSONObject().put("sections", org.json.JSONArray().put(
                org.json.JSONObject().put("episodes", episodes)
            ))))

        val parsed = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)

        assertEquals(40, parsed.size)
        assertEquals(40, parsed.map { it.pageUrl }.distinct().size)
        assertEquals("https://www.bilibili.com/video/BV1page0039X/?p=1", parsed.last().pageUrl)
    }

    @Test fun bilibiliMultipartUploadUsesItsPageListBeforeRelatedSeasonRows() {
        val pages = org.json.JSONArray()
        repeat(40) { index ->
            pages.put(org.json.JSONObject()
                .put("cid", 90_000 + index)
                .put("page", index + 1)
                .put("part", "现场 ${index + 1}"))
        }
        val relatedEpisodes = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", 7001).put("long_title", "推荐片段 1"))
            .put(org.json.JSONObject().put("id", 7002).put("long_title", "推荐片段 2"))
        val payload = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("bvid", "BV1multipart")
            .put("pages", pages)
            .put("ugc_season", org.json.JSONObject().put("sections", org.json.JSONArray().put(
                org.json.JSONObject().put("episodes", relatedEpisodes)
            ))))

        val parsed = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)

        assertEquals(40, parsed.size)
        assertEquals("现场 40", parsed.last().title)
        assertEquals("https://www.bilibili.com/video/BV1multipart/?p=40", parsed.last().pageUrl)
    }

    @Test fun bilibiliSearchDoesNotInferEpisodeCountFromAvTitle() {
        val payload = org.json.JSONObject().put("data", org.json.JSONObject().put("result", org.json.JSONArray().put(
            org.json.JSONObject().put("result_type", "video").put("data", org.json.JSONArray().put(
                org.json.JSONObject().put("title", "少年包青天 第一部【全40集】")
                    .put("arcurl", "https://www.bilibili.com/video/av117369326274203")
            ))
        )))

        val video = NetworkSiteSearchAdapters.parseBilibili(payload).single()

        assertEquals("The title is not a verified episode list", 0, video.episodeCount)
        assertTrue(video.url.contains("/video/av"))
    }

    @Test fun bilibiliSearchUsesGotoUrlAndSeasonIdWhenSearchCardOmitsArcUrl() {
        val withGoto = org.json.JSONObject().put("data", org.json.JSONObject().put("result", org.json.JSONArray().put(
            org.json.JSONObject().put("result_type", "media_bangumi").put("data", org.json.JSONArray().put(
                org.json.JSONObject().put("title", "少年包青天").put("media_id", 778899)
                    .put("goto_url", "https://www.bilibili.com/bangumi/play/ss778899")
                    .put("index_show", "40集全")
            ))
        )))
        val gotoVideo = NetworkSiteSearchAdapters.parseBilibili(withGoto).single()
        assertEquals("https://www.bilibili.com/bangumi/play/ss778899", gotoVideo.url)
        assertEquals("778899", gotoVideo.episodeCollectionId)
        assertEquals(40, gotoVideo.episodeCount)

        val idOnly = org.json.JSONObject().put("data", org.json.JSONObject().put("result", org.json.JSONArray().put(
            org.json.JSONObject().put("result_type", "media_bangumi").put("data", org.json.JSONArray().put(
                org.json.JSONObject().put("title", "少年包青天").put("season_id", 778899)
            ))
        )))
        assertEquals("https://www.bilibili.com/bangumi/play/ss778899", NetworkSiteSearchAdapters.parseBilibili(idOnly).single().url)
    }

    @Test fun bilibiliSeasonEpisodesUseEpIdLinks() {
        val episodes = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", 88001).put("long_title", "第1集").put("badge", "大会员"))
            .put(org.json.JSONObject().put("id", 88002).put("long_title", "第2集").put("badge", "独家"))
        val payload = org.json.JSONObject().put("code", 0).put("result", org.json.JSONObject().put("episodes", episodes))

        val parsed = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)
        assertEquals(2, parsed.size)
        assertEquals("https://www.bilibili.com/bangumi/play/ep88001", parsed[0].pageUrl)
    }

    @Test fun bilibiliSeasonEpisodeCarriesPublicPlaybackIdentityAcrossProcessBoundaries() {
        val payload = org.json.JSONObject().put("code", 0).put("result", org.json.JSONObject().put(
            "episodes", org.json.JSONArray().put(
                org.json.JSONObject()
                    .put("id", 88003)
                    .put("long_title", "Episode 1")
                    .put("bvid", "BV1abc123456")
                    .put("cid", 987654321L)
            )
        ))

        val episode = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload).single()

        assertEquals(
            "https://www.bilibili.com/bangumi/play/ep88003?bvid=BV1abc123456&cid=987654321",
            episode.pageUrl
        )
    }

    @Test fun bilibiliSeasonRowsAlwaysUseTheirOwnEpisodeUrlEvenWhenShareUrlPointsToTheSeason() {
        val rows = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", 101).put("long_title", "第1集")
                .put("share_url", "https://www.bilibili.com/bangumi/play/ss900"))
            .put(org.json.JSONObject().put("id", 140).put("long_title", "第40集")
                .put("share_url", "https://www.bilibili.com/bangumi/play/ss900"))
        val payload = org.json.JSONObject().put("code", 0).put("result", org.json.JSONObject().put("episodes", rows))

        val episodes = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)

        assertEquals(2, episodes.size)
        assertEquals("https://www.bilibili.com/bangumi/play/ep101", episodes[0].pageUrl)
        assertEquals("https://www.bilibili.com/bangumi/play/ep140", episodes[1].pageUrl)
        assertEquals(2, episodes.map { it.pageUrl }.distinct().size)
    }

    @Test fun cloudEpisodeSelectionNeverFallsBackToFirstAndRejectsAmbiguousEpisodeNumbers() {
        val episodes = listOf(
            CloudEpisode("第1集", "https://cdn.example/1.m3u8"),
            CloudEpisode("第23集", "https://cdn.example/23.m3u8"),
            CloudEpisode("第23集 精编版", "https://cdn.example/23-alt.m3u8")
        )

        assertEquals(null, NetworkCloudLibrary.selectExactEpisode(episodes, 40))
        assertEquals(null, NetworkCloudLibrary.selectExactEpisode(episodes, 23))
        assertEquals("https://cdn.example/1.m3u8", NetworkCloudLibrary.selectExactEpisode(episodes, 1)?.url)
    }

    @Test fun providerEpisodeIdentityDoesNotMixPageRecommendationsOrSearchPreview() {
        val provider = listOf(NetworkEpisode("youku:series-a:23", "第一部 第23集", "https://v.youku.com/v_show/id_XseriesA23.html"))
        val page = listOf(NetworkEpisode("youku:series-b:1", "第二部 第1集", "https://v.youku.com/v_show/id_XseriesB1.html"))
        val preview = listOf(NetworkEpisode("youku:preview:1", "第三部 第1集", "https://v.youku.com/v_show/id_XseriesC1.html"))

        val selected = NetworkCatalog.selectSeriesEpisodeCandidates(provider, page, preview, nativeProvider = true)

        assertEquals(provider, selected)
        assertEquals("https://v.youku.com/v_show/id_XseriesA23.html", selected.single().pageUrl)
        assertEquals(preview, NetworkCatalog.selectSeriesEpisodeCandidates(emptyList(), page, preview, nativeProvider = true))
        assertEquals(page + preview, NetworkCatalog.selectSeriesEpisodeCandidates(emptyList(), page, preview, nativeProvider = false))
    }

    @Test fun youkuHydrationKeepsPartNameWhenMatchingEpisodeRows() {
        val root = org.json.JSONObject().put("data", org.json.JSONObject().put("nodes", org.json.JSONArray()
            .put(org.json.JSONObject().put("videoId", "Xpart1-23").put("title", "少年包青天第一部 第23集"))
            .put(org.json.JSONObject().put("videoId", "Xpart3-1").put("title", "少年包青天第三部 第1集"))))

        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(root, "少年包青天第一部")

        assertEquals(1, episodes.size)
        assertEquals("https://v.youku.com/v_show/id_Xpart1-23.html", episodes.single().pageUrl)
    }

    @Test fun youkuHydrationAcceptsNumberedLabelsOnlyForTheExactDetailShow() {
        val root = org.json.JSONObject().put("pageMap", org.json.JSONObject().put("extra", org.json.JSONObject().put("showId", "show-a")))
            .put("data", org.json.JSONObject().put("nodes", org.json.JSONArray()
                .put(org.json.JSONObject().put("videoId", "Xshowa-1").put("title", "第1期"))
                .put(org.json.JSONObject().put("videoId", "Xshowa-2").put("title", "Episode 2"))
                .put(org.json.JSONObject().put("videoId", "Xshowb-1").put("title", "第1期").put("showId", "show-b"))))

        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(root, "我是歌手", "show-a")

        assertEquals(listOf("第1期", "Episode 2"), episodes.map { it.title })
        assertTrue(episodes.all { it.pageUrl.contains("Xshowa-") })
    }

    @Test fun youkuHydrationUsesSelectedEpisodeMetadataWhenDetailHasNoEpisodeArray() {
        val root = org.json.JSONObject().put(
            "pageMap",
            org.json.JSONObject().put(
                "extra",
                org.json.JSONObject()
                    .put("showId", "show-a")
                    .put("videoId", "Xselected-episode")
                    .put("videoTitle", "第二期学员登场")
            )
        )

        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(
            root,
            showTitle = "中国好声音 2013",
            showId = "show-a",
            expectedCount = 12
        )

        assertEquals(1, episodes.size)
        assertEquals("第二期学员登场", episodes.single().title)
        assertEquals("https://v.youku.com/v_show/id_Xselected-episode.html", episodes.single().pageUrl)
    }

    @Test fun youkuHydrationFallsBackToSelectedEpisodeWhenMatchingNodesHaveNoVideos() {
        val root = org.json.JSONObject().put(
            "pageMap",
            org.json.JSONObject().put(
                "extra",
                org.json.JSONObject()
                    .put("showId", "show-a")
                    .put("videoId", "Xselected-episode")
                    .put("videoTitle", "第二期学员登场")
            )
        ).put(
            "data",
            org.json.JSONObject().put(
                "nodes",
                org.json.JSONArray().put(org.json.JSONObject()
                    .put("showId", "show-a")
                    .put("title", "中国好声音 2013"))
            )
        )

        val episodes = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(
            root,
            showTitle = "中国好声音 2013",
            showId = "show-a",
            expectedCount = 12
        )

        assertEquals(1, episodes.size)
        assertEquals("第二期学员登场", episodes.single().title)
        assertEquals("https://v.youku.com/v_show/id_Xselected-episode.html", episodes.single().pageUrl)
    }

    @Test fun youkuHydrationAcceptsUnnumberedVarietyEpisodesInsideMatchingShowNode() {
        val episodes = org.json.JSONArray()
            .put(org.json.JSONObject().put("videoId", "Xvariety-1").put("title", "张碧晨《她说》"))
            .put(org.json.JSONObject().put("videoId", "Xvariety-2").put("title", "周深演唱《大鱼》"))
            .put(org.json.JSONObject().put("videoId", "Xother-show").put("title", "无关节目"))
        val matchingShow = org.json.JSONObject().put("data", org.json.JSONObject()
            .put("showId", "variety-show")
            .put("videoList", episodes))
        val otherShow = org.json.JSONObject().put("data", org.json.JSONObject()
            .put("showId", "another-show")
            .put("videoList", org.json.JSONArray().put(
                org.json.JSONObject().put("videoId", "Xunrelated").put("title", "我是歌手特别推荐")
            )))
        val root = org.json.JSONObject().put("data", org.json.JSONObject()
            .put("nodes", org.json.JSONArray().put(matchingShow).put(otherShow)))

        val result = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(
            root, "中国好声音 2013", "variety-show", expectedCount = 2
        )

        assertEquals(listOf("Xvariety-1", "Xvariety-2"), result.map { it.pageUrl.substringAfter("id_").substringBefore(".") })
        assertEquals(listOf("张碧晨《她说》", "周深演唱《大鱼》"), result.map { it.title })
    }

    @Test fun youkuNumberedMainEpisodesOutrankUnnumberedBonusClipsWhenTruncating() {
        val rows = org.json.JSONArray()
            .put(org.json.JSONObject().put("videoId", "Xep1").put("title", "第1期"))
            .put(org.json.JSONObject().put("videoId", "Xbonus").put("title", "花絮揭秘"))
            .put(org.json.JSONObject().put("videoId", "Xep2").put("title", "第2期"))
        val root = org.json.JSONObject().put("data", org.json.JSONObject()
            .put("nodes", org.json.JSONArray().put(
                org.json.JSONObject().put("data", org.json.JSONObject()
                    .put("showId", "variety-show")
                    .put("videoList", rows))
            )))

        val result = NetworkSiteSearchAdapters.parseYoukuEpisodeHydration(
            root, "我是歌手 2013", "variety-show", expectedCount = 2
        )

        assertEquals(listOf("第1期", "第2期"), result.map { it.title })
    }

    @Test fun youkuPageFallbackCompletesTheDeclaredCollectionWithoutAppendingDuplicateRows() {
        val hydration = listOf(
            NetworkEpisode("youku:1", "第1期", "https://v.youku.com/v_show/id_Xepisode1.html")
        )
        val page = listOf(
            NetworkEpisode("youku:1", "第1期", "https://v.youku.com/v_show/id_Xepisode1.html"),
            NetworkEpisode("youku:2", "第2期", "https://v.youku.com/v_show/id_Xepisode2.html")
        )
        val episodes = NetworkSiteSearchAdapters.mergeYoukuEpisodeLists(hydration, page, expectedCount = 2)
        assertEquals(2, episodes.size)
        assertEquals(listOf("第1期", "第2期"), episodes.map { it.title })
    }

    @Test fun bilibiliSeasonEpisodesIncludeNestedSpecialSectionsWithoutNavigationRows() {
        val main = org.json.JSONArray().put(org.json.JSONObject()
            .put("id", 99001).put("long_title", "Episode 1").put("badge", ""))
        val extras = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", 99002).put("long_title", "Special 1").put("badge", "大会员"))
            .put(org.json.JSONObject().put("title", "更多"))
        val payload = org.json.JSONObject().put("code", 0).put("result", org.json.JSONObject()
            .put("episodes", main)
            .put("section", org.json.JSONArray().put(org.json.JSONObject().put("episodes", extras))))

        val parsed = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)
        assertEquals(listOf("Episode 1", "Special 1"), parsed.map { it.title })
        assertEquals(2, parsed.map { it.pageUrl }.distinct().size)
    }

    @Test fun bilibiliSeasonDoesNotMergeUnrelatedRecommendationSectionEpisodes() {
        val seasonEpisodes = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", 1).put("long_title", "第1集"))
            .put(org.json.JSONObject().put("id", 2).put("long_title", "第2集"))
        val recommendations = org.json.JSONArray()
            .put(org.json.JSONObject().put("id", 90).put("long_title", "推荐剧集 第1集"))
        val payload = org.json.JSONObject().put("code", 0).put("result", org.json.JSONObject()
            .put("season_id", 1234)
            .put("episodes", seasonEpisodes)
            .put("section", org.json.JSONArray().put(org.json.JSONObject().put("episodes", recommendations))))

        val parsed = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)

        assertEquals(listOf("第1集", "第2集"), parsed.map { it.title })
        assertEquals(listOf("https://www.bilibili.com/bangumi/play/ep1", "https://www.bilibili.com/bangumi/play/ep2"), parsed.map { it.pageUrl })
    }

    @Test fun bilibiliBonusSectionsAreExcludedButMainSectionsAreKept() {
        val main = org.json.JSONArray().put(org.json.JSONObject()
            .put("id", 1).put("long_title", "第1集"))
        val payload = org.json.JSONObject().put("code", 0).put("result", org.json.JSONObject()
            .put("episodes", main)
            .put("section", org.json.JSONArray()
                .put(org.json.JSONObject().put("title", "花絮").put("episodes", org.json.JSONArray().put(
                    org.json.JSONObject().put("id", 2).put("long_title", "花絮 第1集"))))
                .put(org.json.JSONObject().put("title", "正片").put("episodes", org.json.JSONArray().put(
                    org.json.JSONObject().put("id", 3).put("long_title", "第2集"))))))

        val parsed = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)

        assertEquals(listOf("第1集", "第2集"), parsed.map { it.title })
    }

    @Test fun bilibiliMixedSeasonAndRecommendationsKeepsEpisodeOrdinalsAndDropsOtherShows() {
        val sectionRows = org.json.JSONArray()
        repeat(40) { index ->
            sectionRows.put(org.json.JSONObject()
                .put("id", 7000 + index)
                .put("long_title", "第${index + 1}集")
                .put("arc", org.json.JSONObject().put("title", "少年包青天 第${index + 1}集")))
        }
        repeat(49) { index ->
            sectionRows.put(org.json.JSONObject()
                .put("id", 9000 + index)
                .put("long_title", "第${index + 1}集")
                .put("arc", org.json.JSONObject().put("title", "其他电视剧 第${index + 1}集")))
        }
        val payload = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("title", "少年包青天")
            .put("section", org.json.JSONArray().put(org.json.JSONObject().put("episode_list", sectionRows))))

        val episodes = NetworkSiteSearchAdapters.parseBilibiliEpisodes(payload)

        assertEquals("Episode ordinals must survive title filtering", 40, episodes.size)
        assertEquals((1..40).map { "第${it}集" }, episodes.map { it.title })
    }

    @Test fun bilibiliUgcCollectionUsesItsDeclaredPageListInsteadOfRecommendedRows() {
        val pages = org.json.JSONArray()
        repeat(40) { index ->
            pages.put(org.json.JSONObject().put("page", index + 1).put("cid", 50_000 + index).put("part", "第" + (index + 1) + "集"))
        }
        val payload = org.json.JSONObject().put("code", 0).put("data", org.json.JSONObject()
            .put("bvid", "BV1targetSeries")
            .put("pages", pages)
            .put("ugc_season", org.json.JSONObject().put("sections", org.json.JSONArray().put(
                org.json.JSONObject().put("episodes", org.json.JSONArray().put(
                    org.json.JSONObject().put("bvid", "BVotherSeries").put("title", "推荐剧集 第1集")
                ))
            ))))

        val parsed = NetworkSiteSearchAdapters.parseBilibiliVideoPages(payload)

        assertEquals(40, parsed.size)
        assertEquals("第40集", parsed.last().title)
        assertEquals("https://www.bilibili.com/video/BV1targetSeries/?p=40", parsed.last().pageUrl)
    }

    @Test fun customSiteUsesGenericEpisodeRules() {
        val site = NetworkSite("custom-site", "Custom", "https://custom.example/", "https://custom.example/search?q={query}")
        val page = Jsoup.parse(
            "<h1>Public Film</h1><div class=episode-list><a href=\"https://cdn.example/film.m3u8\">Episode</a></div>",
            "https://custom.example/watch/1"
        )
        val detail = NetworkCatalog.parseDetail(site, NetworkVideo("film", "Film", page.baseUri()), page)
        assertEquals("Episode", detail.episodes.single().title)
        assertEquals("https://cdn.example/film.m3u8", detail.episodes.single().pageUrl)
    }
    @Test fun resolverPassesThroughPublicHlsAndDashButRejectsInsecureAndLoginPages() {
        val site = NetworkSite("iqiyi", "Fixture", "https://video.example/", "https://video.example/search?q={query}")
        assertEquals("https://cdn.example/episode.m3u8", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("hls", "Episode", "https://cdn.example/episode.m3u8")))
        assertEquals("https://cdn.example/episode.mpd", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("dash", "Episode", "https://cdn.example/episode.mpd")))
        assertEquals("", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("http", "Episode", "http://cdn.example/episode.mp4")))
        assertEquals("", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("login", "\u8bf7\u767b\u5f55\u540e\u89c2\u770b", "https://video.example/login/watch")))
        assertEquals("", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("page", "Episode", "https://video.example/watch/episode")))
        assertEquals("https://cdn.example/episode.mp4", NetworkCatalog.resolveEpisodeMedia(site, NetworkEpisode("vip", "VIP 第1集", "https://cdn.example/episode.mp4", vipRequired = true)))
        assertFalse(NetworkCatalog.isPublicDirectMedia("https://video.example/watch/episode"))
        assertTrue(NetworkCatalog.isPublicDirectMedia("https://cdn.example/episode.ts"))
        assertTrue(NetworkCatalog.isPublicDirectMedia("https://cdn.example/episode.m3u8?token=public"))
    }
    @Test fun publicMediaEmbeddedInEscapedScriptUrlIsResolvedFromOfficialPage() {
        val page = Jsoup.parse(
            "<script>player.src='https:\\/\\/cdn.example\\/episode.m3u8?token=public&amp;quality=1';</script>",
            "https://video.example/watch/episode"
        )
        assertEquals(
            "https://cdn.example/episode.m3u8?token=public&quality=1",
            NetworkCatalog.findInlineMedia(page)
        )
    }
    @Test fun inlineMediaResolverDoesNotSelectPageImagesOrInsecureSources() {
        val page = Jsoup.parse(
            "<script>poster='https://cdn.example/cover.jpg'; source='http://cdn.example/episode.mp4';</script>",
            "https://video.example/watch/episode"
        )
        assertEquals("", NetworkCatalog.findInlineMedia(page))
    }
    @Test fun detailEpisodesCanComeFromEmbeddedHydrationJson() {
        val site = NetworkSite("mango", "Fixture", "https://video.example/", "https://video.example/search?q={query}")
        val page = Jsoup.parse(
            "<h1>Series</h1><script type=\"application/json\">{\"episodes\":[{\"episode_id\":1,\"title\":\"Episode A\",\"url\":\"/play/a\"},{\"episode_id\":2,\"title\":\"Episode B\",\"url\":\"/play/b\"}]}</script>",
            "https://video.example/detail/series"
        )
        val detail = NetworkCatalog.parseDetail(site, NetworkVideo("series", "Series", page.baseUri()), page)
        assertEquals(listOf("Episode A", "Episode B"), detail.episodes.map { it.title })
        assertEquals(listOf("https://video.example/play/a", "https://video.example/play/b"), detail.episodes.map { it.pageUrl })
    }
}
