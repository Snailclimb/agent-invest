package com.agentinvest.sentiment.model;

import com.stock.crawler.model.GubaComment;
import com.stock.crawler.model.GubaPost;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * 带评论的股吧帖子。
 */
@Getter
@Setter
@NoArgsConstructor
public class GubaPostWithComments {

    /**
     * 股吧帖子。
     */
    private GubaPost post;

    /**
     * 精选评论列表。
     */
    private List<GubaComment> topComments;

    public GubaPostWithComments(GubaPost post, List<GubaComment> topComments) {
        this.post = post;
        this.topComments = topComments;
    }

    @Override
    public String toString() {
        return "GubaPostWithComments{" +
                "post=" + post +
                ", commentsCount=" + (topComments != null ? topComments.size() : 0) +
                '}';
    }
}
