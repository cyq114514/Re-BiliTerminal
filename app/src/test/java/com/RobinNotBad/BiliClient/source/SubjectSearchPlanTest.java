package com.RobinNotBad.BiliClient.source;

import com.RobinNotBad.BiliClient.source.model.SourceException;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class SubjectSearchPlanTest {
    static final String CN="银河列车", ALIAS="Night Train";
    static class Fake implements SubjectSearchPlan.Provider {
        Map<String,List<SourceSubject>> memory=new HashMap<>(), site=new HashMap<>();
        List<String> calls=new ArrayList<>(); SourceException fault; boolean stopped, cancelDuring;
        public List<SourceSubject> cached(String k){ return memory.get(k); }
        public List<SourceSubject> fetch(String k) throws SourceException {
            calls.add(k); if(fault!=null) throw fault;
            if(cancelDuring) stopped=true; return site.get(k);
        }
        public boolean cancelled(){ return stopped; }
    }
    static List<SourceSubject> row(String title) {SourceSubject s=new SourceSubject();s.title=title;return Arrays.asList(s);}
    final SubjectSearchPlan plan=SubjectSearchPlan.catalog(CN,CN,ALIAS,true);
    @Test public void fallbackIsPerProviderAndStopsAtRelevantResult() throws Exception {
        Fake a=new Fake();a.site.put(CN,row(CN));assertEquals(SubjectSearchPlan.Outcome.MATCH,plan.run(a).outcome);
        assertEquals(Arrays.asList(CN),a.calls);
        Fake b=new Fake();b.site.put(CN,row("推荐新作"));b.site.put(ALIAS,row(ALIAS));
        assertEquals(ALIAS,plan.run(b).subjects.get(0).title);assertEquals(Arrays.asList(CN,ALIAS),b.calls);
    }
    @Test public void cachedOriginalDoesNotSpendAnotherPrimaryRequest() throws Exception {
        Fake f=new Fake();f.memory.put(ALIAS,row(ALIAS));assertFalse(plan.run(f).fetched);assertTrue(f.calls.isEmpty());
    }
    @Test public void explicitEmptyDifferentFromDenialAndUnmatched() throws Exception {
        Fake f=new Fake();assertEquals(SubjectSearchPlan.Outcome.EMPTY,plan.run(f).outcome);
        Fake denied=new Fake();denied.fault=SourceException.http("fixture",SourceException.Phase.SEARCH,403);
        try {plan.run(denied);fail();}catch(SourceException x){assertEquals(403,x.httpStatus);}
        assertEquals(Arrays.asList(CN),denied.calls);
    }
    @Test public void cancelSuppressesAliasAndPositiveResults() throws Exception {
        Fake f=new Fake();f.cancelDuring=true;f.site.put(CN,row(CN));assertEquals(SubjectSearchPlan.Outcome.CANCELLED,plan.run(f).outcome);
        assertEquals(Arrays.asList(CN),f.calls);
    }
    @Test public void explicitWrongSeasonCannotEnterAutoCandidatesThroughGenericAlias() throws Exception {
        Fake f=new Fake();f.site.put("银河 第二季",row("银河 第一季"));f.site.put("银河",row("银河 season 2"));
        assertEquals("银河 season 2",SubjectSearchPlan.catalog("银河 第二季","银河 第二季","银河",true).run(f).subjects.get(0).title);
        assertFalse(SubjectSearchPlan.matches("同一部长剧第十二季","同一部长剧第十一季"));
    }
    @Test public void manualQueryNeverRunsAnotherAlias() throws Exception {
        Fake f=new Fake();SubjectSearchPlan.catalog(CN,CN,ALIAS,false).run(f);assertEquals(Arrays.asList(CN),f.calls);
    }
    @Test public void freeSearchPreservesProviderResultsAndNoDoubleIdenticalRequest() throws Exception {
        Fake f=new Fake();f.site.put(CN,row("不含关键词的副标题"));assertEquals(SubjectSearchPlan.Outcome.MATCH,SubjectSearchPlan.keyword(CN).run(f).outcome);
        f.calls.clear();f.site.clear();SubjectSearchPlan.catalog("Ab","Ab","ab",true).run(f);assertEquals(Arrays.asList("Ab"),f.calls);
    }
}
