package com.ultron.capture.core.taxonomy

import com.ultron.capture.core.text.Stemmer

data class SubcategorySpec(val name: String, val keywords: Set<String>)

data class CategorySpec(
    val name: String,
    val keywords: Set<String>,
    val subcategories: List<SubcategorySpec> = emptyList(),
)

/** A category as it exists in the user's vault (user-created categories included). */
data class CategoryRef(val name: String, val parent: String? = null)

object DefaultTaxonomy {
    const val UNCATEGORIZED = "Uncategorized"
    const val TASKS = "Tasks"
    const val PROJECTS = "Projects"
    const val IDEAS = "Ideas"

    private fun kw(s: String): Set<String> = s.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    val categories: List<CategorySpec> = listOf(
        CategorySpec(
            "Personal", kw("family,friend,friends,health,fitness,gym,diet,sleep,home,holiday,birthday,relationship,hobby,personal,life,goal,goals,habit,journal,feel,feeling,mood,weekend,travel,trip"),
            listOf(
                SubcategorySpec("Goals", kw("goal,goals,resolution,aim,ambition,habit,habits")),
                SubcategorySpec("Health", kw("health,fitness,gym,diet,sleep,doctor,workout,exercise,nutrition")),
                SubcategorySpec("Journal", kw("journal,feel,feeling,mood,grateful,reflection,today")),
            ),
        ),
        CategorySpec(
            "Work", kw("meeting,meetings,manager,colleague,client,clients,office,deadline,report,stakeholder,team,sprint,standup,okr,kpi,presentation,agenda,minutes,hr,interview,performance,review"),
            listOf(
                SubcategorySpec("Meetings", kw("meeting,meetings,agenda,minutes,standup,attendee,attendees,call")),
                SubcategorySpec("Clients", kw("client,clients,customer,customers,account,proposal")),
                SubcategorySpec("Career", kw("career,promotion,interview,salary,resume,cv,job")),
            ),
        ),
        CategorySpec(
            "Technology", kw("hardware,software,laptop,computer,pc,gpu,cpu,ram,ssd,router,network,wifi,linux,windows,android,ios,phone,server,cloud,device,driver,bios,install,firmware,vpn,firewall,security,cyber,malware,password,encryption,graphics,monitor,keyboard,storage,docker,kubernetes"),
            listOf(
                SubcategorySpec("Hardware", kw("hardware,gpu,cpu,ram,ssd,hdd,motherboard,laptop,monitor,graphics,rtx,gtx,radeon,nvidia,amd,intel,ryzen,keyboard,battery,vram,psu")),
                SubcategorySpec("Software", kw("software,app,application,install,update,windows,linux,macos,android,ios,driver,program,tool,version")),
                SubcategorySpec("Networking", kw("network,networking,router,wifi,ethernet,dns,ip,tcp,udp,lan,vpn,port,bandwidth,switch,subnet")),
                SubcategorySpec("Cybersecurity", kw("security,cybersecurity,malware,virus,phishing,encryption,password,firewall,vulnerability,exploit,2fa,mfa,breach,ransomware")),
            ),
        ),
        CategorySpec(
            "Artificial Intelligence", kw("ai,llm,llms,gpt,chatgpt,claude,gemini,llama,mistral,ollama,model,models,neural,transformer,prompt,prompting,embedding,embeddings,inference,agent,agents,openai,anthropic,machine,learning,ml,deep,fine-tune,finetune,rag,token,tokens,diffusion,huggingface,lora,quantization,gguf"),
            listOf(
                SubcategorySpec("AI Models", kw("gpt,claude,gemini,llama,mistral,qwen,deepseek,model,models,benchmark,parameters,context,window,comparison,opus,sonnet,haiku")),
                SubcategorySpec("Local LLMs", kw("local,ollama,lm,studio,llama.cpp,gguf,quantization,quantized,vram,offline,self-hosted,gpu,koboldcpp,vllm")),
                SubcategorySpec("Machine Learning", kw("machine,learning,ml,training,dataset,regression,classification,neural,network,gradient,loss,epoch,pytorch,tensorflow,scikit")),
                SubcategorySpec("AI Automation", kw("automation,agent,agents,workflow,n8n,zapier,pipeline,autonomous,tool,tools,mcp")),
                SubcategorySpec("AI Research", kw("paper,research,arxiv,study,alignment,interpretability,scaling,benchmark,findings")),
            ),
        ),
        CategorySpec(
            "Programming", kw("code,coding,programming,python,kotlin,java,javascript,typescript,rust,go,c++,c#,function,class,api,bug,debug,compile,git,github,repository,library,framework,sql,database,regex,algorithm,variable,loop,async,react,android,gradle,npm,pip,script,error,exception,stack"),
            listOf(
                SubcategorySpec("Python", kw("python,pip,django,flask,pandas,numpy,py,venv")),
                SubcategorySpec("Web Development", kw("javascript,typescript,react,html,css,node,npm,frontend,backend,web,next.js,vue")),
                SubcategorySpec("Mobile Development", kw("android,kotlin,ios,swift,compose,jetpack,gradle,apk,flutter")),
                SubcategorySpec("Databases", kw("sql,database,sqlite,postgres,mysql,query,index,schema,table")),
                SubcategorySpec("Troubleshooting", kw("bug,error,exception,fix,crash,debug,stacktrace,issue,broken,troubleshoot")),
            ),
        ),
        CategorySpec(
            "Research", kw("research,study,paper,papers,source,sources,evidence,findings,hypothesis,experiment,survey,analysis,data,results,literature,citation,journal,methodology"),
            listOf(
                SubcategorySpec("Papers", kw("paper,papers,arxiv,journal,publication,doi,citation")),
                SubcategorySpec("Findings", kw("findings,results,evidence,conclusion,data")),
            ),
        ),
        CategorySpec(
            PROJECTS, kw("project,projects,milestone,milestones,roadmap,launch,build,building,prototype,mvp,phase,plan,scope,release,version,feature,features,backlog"),
            listOf(
                SubcategorySpec("Active Projects", kw("working,current,currently,active,ongoing,progress,sprint,this week")),
                SubcategorySpec("Future Projects", kw("future,someday,later,eventually,plan,planned,maybe,would like")),
                SubcategorySpec("Completed Projects", kw("completed,finished,done,shipped,launched,released")),
            ),
        ),
        CategorySpec(
            "Business", kw("business,startup,company,revenue,customers,market,marketing,sales,product,pricing,profit,competitor,competitors,brand,strategy,funding,investor,saas,monetize,monetization,b2b,b2c,growth"),
            listOf(
                SubcategorySpec("Business Ideas", kw("idea,startup,opportunity,niche,could,sell")),
                SubcategorySpec("Marketing", kw("marketing,brand,seo,ads,social,campaign,audience,content")),
                SubcategorySpec("Strategy", kw("strategy,competitor,market,positioning,pricing")),
            ),
        ),
        CategorySpec(
            "Finance", kw("money,finance,financial,budget,invest,investing,investment,stock,stocks,shares,etf,crypto,bitcoin,savings,salary,tax,taxes,expense,expenses,bank,loan,mortgage,interest,super,superannuation,dividend,price,cost,income"),
            listOf(
                SubcategorySpec("Budgeting", kw("budget,expense,expenses,spending,bills,savings,cost")),
                SubcategorySpec("Investing", kw("invest,investing,investment,stock,stocks,etf,shares,dividend,portfolio,crypto,bitcoin")),
                SubcategorySpec("Tax", kw("tax,taxes,deduction,return,ato,irs")),
            ),
        ),
        CategorySpec(
            "Learning", kw("learn,learning,learned,learnt,course,courses,tutorial,lesson,study,studying,book,books,read,reading,exam,university,school,class,lecture,notes,skill,skills,practice,understand,concept,concepts"),
            listOf(
                SubcategorySpec("Courses", kw("course,courses,lecture,lesson,module,udemy,coursera,class")),
                SubcategorySpec("Books", kw("book,books,read,reading,author,chapter")),
                SubcategorySpec("Concepts", kw("concept,concepts,definition,principle,theory,understand")),
            ),
        ),
        CategorySpec(
            IDEAS, kw("idea,ideas,what if,brainstorm,concept,imagine,could build,maybe,invent,inspiration,thought,thoughts,possibility,shower thought"),
            listOf(
                SubcategorySpec("App Ideas", kw("app,application,software,tool,platform,website")),
                SubcategorySpec("Creative Ideas", kw("story,write,music,art,design,video,content,game")),
            ),
        ),
        CategorySpec(
            TASKS, kw("todo,to-do,task,tasks,remind,reminder,need to,must,deadline,due,buy,call,email,book,schedule,pay,submit,finish,complete,checklist"),
            listOf(
                SubcategorySpec("Errands", kw("buy,shop,shopping,pick up,groceries,pay,bill")),
                SubcategorySpec("Reminders", kw("remind,reminder,remember,don't forget")),
            ),
        ),
        CategorySpec(
            "References", kw("http,https,www,link,url,documentation,docs,reference,manual,guide,cheatsheet,cheat,sheet,spec,specification,wiki,source,quote,quotes"),
            listOf(
                SubcategorySpec("Links", kw("http,https,www,link,url,website")),
                SubcategorySpec("Quotes", kw("quote,quotes,said,saying")),
                SubcategorySpec("Documentation", kw("documentation,docs,manual,guide,reference,spec,cheatsheet")),
            ),
        ),
        CategorySpec(
            "General Knowledge", kw("general,fact,facts,interesting,trivia,history,science,did you know,fun,random,space,animal,animals,nature,world,country,planet"),
            listOf(
                SubcategorySpec("Science", kw("science,physics,chemistry,biology,space,planet,universe,atom")),
                SubcategorySpec("History", kw("history,historical,war,ancient,century,empire")),
            ),
        ),
        CategorySpec(UNCATEGORIZED, emptySet()),
    )

    val names: List<String> = categories.map { it.name }

    fun find(name: String): CategorySpec? = categories.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** Stemmed keyword profiles, computed once. Multi-word phrases are kept as phrases. */
    internal val stemmedProfiles: Map<String, Set<String>> by lazy {
        categories.associate { c -> c.name to c.keywords.map(::stemKeyword).toSet() }
    }

    internal fun stemKeyword(k: String): String = if (' ' in k) k else Stemmer.stem(k)
}
