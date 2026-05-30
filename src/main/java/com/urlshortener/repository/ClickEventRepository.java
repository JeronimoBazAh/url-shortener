package com.urlshortener.repository;

import com.urlshortener.model.ClickEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ClickEventRepository extends JpaRepository<ClickEvent, Long> {

    @Query("SELECT c.clickDate, COUNT(c) FROM ClickEvent c WHERE c.code = :code GROUP BY c.clickDate ORDER BY c.clickDate DESC")
    List<Object[]> countClicksByDay(String code);
}
