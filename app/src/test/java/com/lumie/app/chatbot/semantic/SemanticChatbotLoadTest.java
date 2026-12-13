package com.lumie.app.chatbot.semantic;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lumie.auth.adapter.out.config.SessionConfig;
import com.lumie.auth.application.dto.request.LoginRequest;
import com.lumie.auth.application.service.AuthSessionService;
import com.lumie.auth.domain.vo.DeviceCategory;
import com.lumie.auth.domain.vo.SessionMetadata;
import com.lumie.common.tenant.TenantContextHolder;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

/** Code-only load lane. No provider calls or browser-latency claim. */
@org.springframework.boot.test.context.SpringBootTest(classes = com.lumie.app.LumieApplication.class,
        webEnvironment = org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT)
@Tag("integration")
class SemanticChatbotLoadTest extends SemanticApiTestBase {
    private final ObjectMapper mapper;
    private final AuthSessionService authentication;
    private final SessionConfig sessions;
    private final RabbitTemplate rabbit;
    private final int port;
    private final HttpClient http=HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
    private final ConcurrentHashMap<Integer,AtomicInteger> statuses=new ConcurrentHashMap<>();
    private final AtomicInteger inflight=new AtomicInteger();
    private final AtomicInteger peak=new AtomicInteger();
    private JsonNode workerRuntime;
    private record Work(String message,String query,String expected,Long count) {}
    private record Result(String metric,double registrationMs,double completionMs,String outcome) {}
    private static final List<Work> WORK=List.of(
        new Work("활성 학생 수를 알려줘","{\"metric\":\"students.active_count\",\"activeOnly\":true}","3명",3L),
        new Work("활성 학생 명단을 보여줘","{\"metric\":\"students.active_list\",\"activeOnly\":true,\"page\":0}","이서연",null),
        new Work("A반 수강 명단을 알려줘","{\"metric\":\"classes.members\",\"classTarget\":{\"name\":\"A반\",\"fromContext\":false},\"page\":0}","김민준",null),
        new Work("A반 B반 중복 제외 인원을 알려줘","{\"metric\":\"classes.distinct_student_count\",\"classes\":[{\"name\":\"A반\",\"fromContext\":false},{\"name\":\"B반\",\"fromContext\":false}]}","3명",3L),
        new Work("이서연 학생을 찾아줘","{\"metric\":\"students.find\",\"student\":{\"name\":\"이서연\",\"fromContext\":false}}","이서연",null),
        new Work("이서연 E1 성적을 알려줘","{\"metric\":\"students.exam_scores\",\"student\":{\"name\":\"이서연\",\"fromContext\":false},\"exam\":{\"name\":\"진단평가 E1\",\"fromContext\":false},\"page\":0}","100점",null),
        new Work("진단평가 E1을 찾아줘","{\"metric\":\"exams.find\",\"exam\":{\"name\":\"진단평가 E1\",\"fromContext\":false}}","진단평가 E1",null),
        new Work("진단평가 E1 평균을 알려줘","{\"metric\":\"exams.statistics\",\"exam\":{\"name\":\"진단평가 E1\",\"fromContext\":false},\"classScope\":[]}","평균 80.00점",null),
        new Work("기초 과제 A1을 찾아줘","{\"metric\":\"assignments.find\",\"assignment\":{\"name\":\"기초 과제 A1\",\"fromContext\":false}}","기초 과제 A1",null),
        new Work("기초 과제 A1 제출률을 알려줘","{\"metric\":\"assignments.submission_statistics\",\"assignment\":{\"name\":\"기초 과제 A1\",\"fromContext\":false},\"includeUnsubmitted\":false}","제출 3/4명 · 제출률 75.0%",null)
    );
    @Autowired SemanticChatbotLoadTest(ObjectMapper mapper,AuthSessionService authentication,SessionConfig sessions,RabbitTemplate rabbit,@Value("${local.server.port}") int port) {
        this.mapper=mapper;this.authentication=authentication;this.sessions=sessions;this.rabbit=rabbit;this.port=port;
    }
    @Test @Timeout(value=5,unit=TimeUnit.MINUTES)
    void twoHundredQuestionsTraverseTheRealOutboxQueueAndDomainPath() throws Exception {
        var cookies=seedAndLoginStaff();
        new RabbitAdmin(rabbit.getConnectionFactory()).declareQueue(new Queue("chatbot.turn-request",true));
        Process worker=startWorker();
        try {
            for (int i=0;i<10;i++) assertThat(run(cookies.get(40+i),WORK.get(i)).outcome()).as("Warm-up capability %s",i).isEqualTo("completed");
            statuses.clear();peak.set(0);
            var start=new CountDownLatch(1);
            var results=new ArrayList<Result>();
            long begun=System.nanoTime();
            try (var executor=Executors.newFixedThreadPool(20)) {
                var futures=new ArrayList<java.util.concurrent.Future<List<Result>>>();
                for (int client=0;client<20;client++) {
                    final int owner=client;
                    futures.add(executor.submit(() -> {
                        start.await();var own=new ArrayList<Result>();
                        for (int n=0;n<10;n++) own.add(run(cookies.get(owner*2+n%2),WORK.get((owner+n)%10)));
                        return own;
                    }));
                }
                start.countDown();
                for (var future:futures) results.addAll(future.get(240,TimeUnit.SECONDS));
            }
            var report=mapper.createObjectNode().put("scriptedMeaning",true).put("browserMeasured",false)
                    .put("observedAt",java.time.Instant.now().toString()).put("runId",UUID.randomUUID().toString())
                    .put("submitted",results.size()).put("concurrency",20).put("peakInflight",peak.get())
                    .put("warmup",10).put("staff",40).put("requestsPerStaff",5)
                    .put("elapsedMs",(System.nanoTime()-begun)/1_000_000.0);
            long completed=results.stream().filter(r -> r.outcome().equals("completed")).count();
            double registration=p95(results.stream().map(Result::registrationMs).toList());
            double completion=p95(results.stream().map(Result::completionMs).toList());
            report.put("completed",completed).put("registrationP95Ms",registration).put("apiPollCompletionP95Ms",completion);
            report.put("completedPerSecond",completed/(report.path("elapsedMs").asDouble()/1000));
            report.put("javaRuntime",System.getProperty("java.version")).put("os",System.getProperty("os.name"))
                    .put("availableProcessors",Runtime.getRuntime().availableProcessors()).put("workerPrefetch",4).put("fixturePageSize",2);
            report.set("workerRuntime",workerRuntime);
            report.set("perMetricCount",mapper.valueToTree(results.stream().collect(java.util.stream.Collectors.groupingBy(Result::metric,java.util.stream.Collectors.counting()))));
            report.set("outcomes",mapper.valueToTree(results.stream().collect(java.util.stream.Collectors.groupingBy(Result::outcome,java.util.stream.Collectors.counting()))));
            report.set("httpStatuses",mapper.valueToTree(statuses));report.set("cases",mapper.valueToTree(results));
            Path output=Path.of(System.getProperty("lumie.semantic.loadReport","build/reports/semantic-load/result.json"));
            Files.createDirectories(output.toAbsolutePath().getParent());mapper.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);
            assertThat(results).hasSize(200);assertThat(completed).as("All cases must complete correctly; report %s",output).isEqualTo(200);
            assertThat(peak.get()).isEqualTo(20);assertThat(registration).as("Registration p95 ms").isLessThanOrEqualTo(750);
            assertThat(completion).as("API polling completion p95 ms; excludes real model/browser").isLessThanOrEqualTo(10_000);
        } finally {
            worker.destroy();if (!worker.waitFor(5,TimeUnit.SECONDS)) worker.destroyForcibly();
        }
    }
    private static double p95(List<Double> values) {
        return values.stream().sorted().toList().get((int)Math.ceil(values.size()*0.95)-1);
    }
    private Result run(String cookie,Work work) {
        long start=System.nanoTime();double registration=0;String metric="unknown";
        peak.accumulateAndGet(inflight.incrementAndGet(),Math::max);
        try {
            metric=mapper.readTree(work.query()).path("metric").asText();
            var conversation=request("POST","/v1/chatbot/conversations",cookie,null);
            if (conversation.statusCode()!=201) return outcome(metric,start,registration,"registration_http_"+conversation.statusCode());
            long id=mapper.readTree(conversation.body()).path("conversationId").asLong();
            var accepted=request("POST","/v1/chatbot/conversations/"+id+"/turns",cookie,mapper.createObjectNode().put("message",work.message()).toString());
            registration=elapsed(start);
            if (accepted.statusCode()!=202) return outcome(metric,start,registration,"registration_http_"+accepted.statusCode());
            long turn=mapper.readTree(accepted.body()).path("turnId").asLong();
            while (elapsed(start)<50_000) {
                var fetched=request("GET","/v1/chatbot/conversations/"+id+"/turns/"+turn,cookie,null);
                if (fetched.statusCode()!=200) return outcome(metric,start,registration,"poll_http_"+fetched.statusCode());
                var body=mapper.readTree(fetched.body());String status=body.path("status").asText();
                if (status.equals("FAILED")) return outcome(metric,start,registration,"failed");
                if (status.equals("COMPLETED")) {
                    var answer=body.path("response");
                    boolean correct=answer.path("templateCode").asText().equals("facts") && answer.path("text").asText().contains(work.expected())
                            && (work.count()==null || answer.path("count").asLong(-1)==work.count());
                    if (metric.equals("students.active_list") || metric.equals("classes.members")) {
                        var expected=metric.equals("students.active_list")?java.util.Set.of(910111L,910112L,910113L):java.util.Set.of(910111L,910112L);
                        var actual=new java.util.HashSet<Long>();var items=answer.path("items");
                        for (var row:items) actual.add(row.path("id").asLong());
                        correct=correct && items.isArray() && items.size()==expected.size() && actual.equals(expected);
                    }
                    return outcome(metric,start,registration,correct?"completed":"wrong_answer");
                }
                Thread.sleep(1000);
            }
            return outcome(metric,start,registration,"timeout");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();return outcome(metric,start,registration,"interrupted");
        } catch (Exception error) {
            return outcome(metric,start,registration,"transport_or_contract_error");
        } finally { inflight.decrementAndGet(); }
    }
    private static double elapsed(long start) { return (System.nanoTime()-start)/1_000_000.0; }
    private static Result outcome(String metric,long start,double registration,String outcome) {
        double elapsed=elapsed(start);return new Result(metric,registration==0?elapsed:registration,elapsed,outcome);
    }
    private HttpResponse<String> request(String method,String path,String cookie,String body) throws Exception {
        var request=HttpRequest.newBuilder(URI.create("http://localhost:"+port+path)).timeout(Duration.ofSeconds(5))
                .header("Cookie",cookie).header("Origin","http://localhost:"+port).header("X-Tenant-Slug","semantic-a");
        if (method.equals("POST")) request.header("Idempotency-Key",UUID.randomUUID().toString()).header("Content-Type","application/json")
                .POST(body==null?HttpRequest.BodyPublishers.noBody():HttpRequest.BodyPublishers.ofString(body));
        else request.GET();
        var result=http.send(request.build(),HttpResponse.BodyHandlers.ofString());statuses.computeIfAbsent(result.statusCode(),ignored -> new AtomicInteger()).incrementAndGet();return result;
    }
    private List<String> seedAndLoginStaff() throws Exception {
        try (var connection=DATABASE.adminConnection()) {
            try (var users=connection.prepareStatement("INSERT INTO users(id,user_login_id,password_hash,name,role,status,tenant_id) SELECT ?,?,password_hash,?,'MANAGER','ACTIVE',910001 FROM users WHERE id=910101");
                 var staff=connection.prepareStatement("INSERT INTO staff(id,user_id,user_login_id,is_active,employment_status,tenant_id) VALUES (?,?,?,true,'ACTIVE',910001)")) {
                for (int i=0;i<50;i++) {
                    long user=920000+i;String login="semantic_load_"+i;
                    users.setLong(1,user);users.setString(2,login);users.setString(3,"합성 부하 직원 "+i);users.addBatch();
                    staff.setLong(1,921000+i);staff.setLong(2,user);staff.setString(3,login);staff.addBatch();
                }
                users.executeBatch();staff.executeBatch();
            }
        }
        var cookies=new ArrayList<String>();
        for (int i=0;i<50;i++) {
            final String login="semantic_load_"+i;
            var session=TenantContextHolder.withinContext("semantic-a",SemanticFixtureDatabase.TENANT_A,
                    () -> authentication.login(new LoginRequest(login,"semantic-fixture-only"),new SessionMetadata("semantic-load",DeviceCategory.PC)));
            cookies.add(sessions.getCookieName()+"="+session.sessionId());
        }
        return cookies;
    }
    private Process startWorker() throws Exception {
        Path root=Path.of(System.getProperty("lumie.semantic.workerRoot"));Path service=root.resolve("services/chatbot");
        var config=mapper.createObjectNode().put("backendUrl","http://localhost:"+port).put("hmacSecret",HMAC_SECRET)
                .put("rabbitHost",RABBIT.getHost()).put("rabbitPort",RABBIT.getMappedPort(5672)).put("queue","chatbot.turn-request");
        var queries=config.putObject("queries");for (var work:WORK) queries.set(work.message(),mapper.readTree(work.query()));
        Path diagnostics=Files.createTempFile("lumie-load-worker-",".log");
        var builder=new ProcessBuilder(service.resolve(".venv/bin/python").toString(),service.resolve("tests/acceptance/semantic_load_worker.py").toString())
                .directory(service.toFile()).redirectError(diagnostics.toFile());
        builder.environment().put("PYTHONPATH",service+java.io.File.pathSeparator+root);
        var worker=builder.start();
        try {
            try (var input=worker.getOutputStream()) { mapper.writeValue(input,config); }
            var reader=new BufferedReader(new InputStreamReader(worker.getInputStream(),java.nio.charset.StandardCharsets.UTF_8));
            var ready=new FutureTask<String>(reader::readLine);Thread.ofVirtual().start(ready);
            var response=mapper.readTree(ready.get(30,TimeUnit.SECONDS));
            assertThat(response.path("ready").asBoolean()).as("Long-lived Worker ready; fixed diagnostics %s",diagnostics).isTrue();
            assertThat(response.path("runtime").path("owningEnvironment").asBoolean()).isTrue();workerRuntime=response.path("runtime").deepCopy();return worker;
        } catch (Exception | AssertionError error) { worker.destroyForcibly();throw error; }
    }
}
